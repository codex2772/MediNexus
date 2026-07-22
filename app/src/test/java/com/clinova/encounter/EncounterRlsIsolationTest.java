package com.clinova.encounter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.clinova.AbstractPostgresIT;
import com.clinova.encounter.EncounterService.CreateEncounterCommand;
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

/** New table, new proof (Step 7): raw-SQL, no-tenant-predicate isolation on {@code encounter}. */
class EncounterRlsIsolationTest extends AbstractPostgresIT {

    private static final UUID SYSTEM_ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000000");

    @Autowired
    private TenantProvisioningService tenants;
    @Autowired
    private EncounterService encounters;
    @Autowired
    private DataSource dataSource;

    @Test
    void encounter_table_isolates_tenants_at_the_database() throws SQLException {
        UUID tenantA = UUID.randomUUID();
        UUID tenantB = UUID.randomUUID();
        tenants.createOrganization(tenantA, null, "Enc Tenant A");
        tenants.createOrganization(tenantB, null, "Enc Tenant B");

        UUID facilityId = UUID.randomUUID();
        UUID encA;
        TenantContext.set(tenantA, SYSTEM_ACTOR);
        try {
            encA = encounters.create(new CreateEncounterCommand(UUID.randomUUID(), UUID.randomUUID(), facilityId,
                    null, null, null, null, 120, 80, null, "sore throat", "J06.9", "paracetamol"));
        } finally {
            TenantContext.clear();
        }

        assertThat(countById(tenantB, encA)).as("tenant B cannot see A's encounter").isZero();
        assertThat(countById(tenantA, encA)).as("tenant A sees its own encounter").isEqualTo(1);
        assertThat(updateStatus(tenantB, encA)).as("tenant B cannot UPDATE A's encounter").isZero();
        assertThatThrownBy(() -> insertRow(tenantB, tenantA))
                .as("tenant B cannot INSERT an encounter owned by A — WITH CHECK violation")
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

    private long countById(UUID scope, UUID id) throws SQLException {
        return asTenant(scope, c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT count(*) FROM encounter WHERE id = ?")) {
                ps.setObject(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getLong(1);
                }
            }
        });
    }

    private int updateStatus(UUID scope, UUID id) throws SQLException {
        return asTenant(scope, c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE encounter SET status = 'COMPLETED' WHERE id = ?")) {
                ps.setObject(1, id);
                return ps.executeUpdate();
            }
        });
    }

    private void insertRow(UUID scope, UUID rowTenant) throws SQLException {
        asTenant(scope, c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO encounter (id, tenant_id, patient_id, provider_user_id, facility_id, status) "
                            + "VALUES (?, ?, ?, ?, ?, 'DRAFT')")) {
                ps.setObject(1, UUID.randomUUID());
                ps.setObject(2, rowTenant);
                ps.setObject(3, UUID.randomUUID());
                ps.setObject(4, UUID.randomUUID());
                ps.setObject(5, UUID.randomUUID());
                return ps.executeUpdate();
            }
        });
    }
}
