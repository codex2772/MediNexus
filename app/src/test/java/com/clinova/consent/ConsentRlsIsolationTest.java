package com.clinova.consent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.clinova.AbstractPostgresIT;
import com.clinova.consent.ConsentService.CaptureConsentCommand;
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
 * New table, new proof (ADR-0019 Step 7) — the same raw-SQL, no-tenant-predicate isolation test every
 * module ships, run against {@code consent_record}. Queries go through the least-privilege
 * {@code clinova_app} datasource, so only RLS can be doing the filtering.
 */
class ConsentRlsIsolationTest extends AbstractPostgresIT {

    private static final UUID SYSTEM_ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000000");

    @Autowired
    private TenantProvisioningService tenants;
    @Autowired
    private ConsentService consent;
    @Autowired
    private DataSource dataSource;

    @Test
    void consent_record_isolates_tenants_at_the_database() throws SQLException {
        UUID tenantA = UUID.randomUUID();
        UUID tenantB = UUID.randomUUID();
        tenants.createOrganization(tenantA, null, "Consent Tenant A");
        tenants.createOrganization(tenantB, null, "Consent Tenant B");

        UUID facilityId = UUID.randomUUID();
        UUID subjectId = UUID.randomUUID();
        UUID recordA;
        TenantContext.set(tenantA, SYSTEM_ACTOR);
        try {
            recordA = consent.capture(new CaptureConsentCommand(ConsentSubjectType.PATIENT, subjectId,
                    ConsentPurpose.MARKETING_COMMUNICATION, CapturedVia.DIGITAL_FORM, "v1-2026-07", facilityId));
        } finally {
            TenantContext.clear();
        }

        assertThat(countById(tenantB, recordA)).as("tenant B cannot see A's consent record").isZero();
        assertThat(countById(tenantA, recordA)).as("tenant A sees its own consent record").isEqualTo(1);
        assertThat(updateById(tenantB, recordA)).as("tenant B cannot UPDATE A's record").isZero();
        assertThatThrownBy(() -> insertRow(tenantB, tenantA))
                .as("tenant B cannot INSERT a record owned by A — WITH CHECK violation")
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

    private long countById(UUID scope, UUID recordId) throws SQLException {
        return asTenant(scope, c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT count(*) FROM consent_record WHERE id = ?")) {
                ps.setObject(1, recordId);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getLong(1);
                }
            }
        });
    }

    private int updateById(UUID scope, UUID recordId) throws SQLException {
        return asTenant(scope, c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE consent_record SET status = 'WITHDRAWN' WHERE id = ?")) {
                ps.setObject(1, recordId);
                return ps.executeUpdate();
            }
        });
    }

    private void insertRow(UUID scope, UUID rowTenant) throws SQLException {
        asTenant(scope, c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO consent_record (id, tenant_id, subject_type, subject_id, purpose, status, "
                            + "captured_via, notice_version) "
                            + "VALUES (?, ?, 'PATIENT', ?, 'MARKETING_COMMUNICATION', 'GRANTED', 'DIGITAL_FORM', 'v1')")) {
                ps.setObject(1, UUID.randomUUID());
                ps.setObject(2, rowTenant);
                ps.setObject(3, UUID.randomUUID());
                return ps.executeUpdate();
            }
        });
    }
}
