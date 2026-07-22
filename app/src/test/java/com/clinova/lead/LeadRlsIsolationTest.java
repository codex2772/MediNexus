package com.clinova.lead;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.clinova.AbstractPostgresIT;
import com.clinova.lead.LeadService.CaptureLeadCommand;
import com.clinova.shared.TenantContext;
import com.clinova.tenant.TenantProvisioningService;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * New table, new proof (Step 8) — the same raw-SQL, no-tenant-predicate isolation test from every prior
 * module, run against {@code lead}. Only RLS can be doing the filtering (queries go through the
 * least-privilege {@code clinova_app} datasource).
 */
class LeadRlsIsolationTest extends AbstractPostgresIT {

    private static final UUID SYSTEM_ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000000");

    @Autowired
    private TenantProvisioningService tenants;
    @Autowired
    private LeadService leads;
    @Autowired
    private DataSource dataSource;

    @Test
    void lead_table_isolates_tenants_at_the_database() throws SQLException {
        UUID tenantA = UUID.randomUUID();
        UUID tenantB = UUID.randomUUID();
        tenants.createOrganization(tenantA, null, "Lead Tenant A");
        tenants.createOrganization(tenantB, null, "Lead Tenant B");

        UUID facilityId = UUID.randomUUID();
        UUID leadA;
        TenantContext.set(tenantA, SYSTEM_ACTOR);
        try {
            leadA = leads.capture(new CaptureLeadCommand(LeadSource.REFERRAL, "Anita Rao",
                    "+919800000001", null, facilityId, null, null));
        } finally {
            TenantContext.clear();
        }

        assertThat(countLeadById(tenantB, leadA)).as("tenant B cannot see A's lead").isZero();
        assertThat(countLeadById(tenantA, leadA)).as("tenant A sees its own lead").isEqualTo(1);
        assertThat(updateLeadStatusById(tenantB, leadA)).as("tenant B cannot UPDATE A's lead").isZero();
        assertThatThrownBy(() -> insertLeadRow(tenantB, tenantA))
                .as("tenant B cannot INSERT a lead owned by A — WITH CHECK violation")
                .isInstanceOf(SQLException.class);
    }

    private interface Work<T> {
        T run(Connection c) throws SQLException;
    }

    private <T> T asTenant(UUID tenant, Work<T> work) throws SQLException {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            try (PreparedStatement ps = c.prepareStatement("SELECT set_config('app.current_tenant', ?, true)")) {
                ps.setString(1, tenant.toString());
                ps.execute();
            }
            try {
                return work.run(c);
            } finally {
                c.rollback();
            }
        }
    }

    private long countLeadById(UUID scope, UUID leadId) throws SQLException {
        return asTenant(scope, c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT count(*) FROM lead WHERE id = ?")) {
                ps.setObject(1, leadId);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getLong(1);
                }
            }
        });
    }

    private int updateLeadStatusById(UUID scope, UUID leadId) throws SQLException {
        return asTenant(scope, c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE lead SET status = 'LOST' WHERE id = ?")) {
                ps.setObject(1, leadId);
                return ps.executeUpdate();
            }
        });
    }

    private void insertLeadRow(UUID scope, UUID rowTenant) throws SQLException {
        asTenant(scope, c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO lead (id, tenant_id, source, contact_name, status) VALUES (?, ?, 'WALK_IN', 'X', 'NEW')")) {
                ps.setObject(1, UUID.randomUUID());
                ps.setObject(2, rowTenant);
                return ps.executeUpdate();
            }
        });
    }
}
