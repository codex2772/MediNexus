package com.clinova.spine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.clinova.AbstractPostgresIT;
import com.clinova.patient.PatientRepository;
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
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;

/**
 * Closes the connection-pool safety gap flagged when the {@code set_config} tenant-binding was first
 * built (ADR-0005). Pool size is pinned to 1 so the same physical connection is reused across steps —
 * a leak, if present, is observable.
 *
 * <p>Both probes use RAW JDBC (bypassing Hibernate's tenant resolver, which would otherwise re-apply
 * the GUC on every checkout and mask a leak). A raw checkout is exactly the path — Flyway, actuator,
 * ad-hoc JDBC — where a stale GUC would actually escape.
 */
@TestPropertySource(properties = "spring.datasource.hikari.maximum-pool-size=1")
class PoolSafetyIntegrationTest extends AbstractPostgresIT {

    @Autowired
    private TenantProvisioningService tenants;
    @Autowired
    private DataSource dataSource;
    @Autowired
    private FailingOps failingOps;

    @TestConfiguration
    static class Beans {
        @Bean
        FailingOps failingOps(PatientRepository patients) {
            return new FailingOps(patients);
        }
    }

    /** A transactional unit of work that binds the connection to the current tenant, then fails. */
    static class FailingOps {
        private final PatientRepository patients;

        FailingOps(PatientRepository patients) {
            this.patients = patients;
        }

        @Transactional
        public void readThenThrow() {
            patients.count(); // forces connection checkout under the current tenant (GUC set to it)
            throw new IllegalStateException("simulated mid-request failure before any reset");
        }
    }

    @Test
    void connection_with_no_tenant_context_is_fail_closed() throws SQLException {
        UUID tenantA = UUID.randomUUID();
        tenants.createOrganization(tenantA, null, "Pool-safety tenant A");
        UUID patientA = seedPatient(tenantA);

        assertThat(countPatientById(patientA, "")) // empty GUC
                .as("empty app.current_tenant must match NO rows (fail-closed, not open)").isZero();
        assertThat(countPatientByIdNoTenant(patientA)) // GUC never set on this checkout
                .as("unset app.current_tenant must match NO rows").isZero();
        assertThat(countPatientById(patientA, tenantA.toString()))
                .as("sanity: scoped to its own tenant the row IS visible").isEqualTo(1);
    }

    @Test
    void exception_mid_request_does_not_leak_tenant_into_the_next_checkout() throws SQLException {
        UUID tenantA = UUID.randomUUID();
        tenants.createOrganization(tenantA, null, "Pool-safety tenant B");
        UUID patientA = seedPatient(tenantA);

        // Bind tenant A, run a Hibernate op that throws AFTER the connection was bound to A.
        TenantContext.set(tenantA, null);
        try {
            assertThatThrownBy(failingOps::readThenThrow).isInstanceOf(IllegalStateException.class);
        } finally {
            TenantContext.clear();
        }

        // The SAME pooled connection (pool size 1) must come back clean.
        assertThat(currentTenantSetting())
                .as("GUC reset on connection release, even after an exception/rollback").isBlank();
        assertThat(countPatientByIdNoTenant(patientA))
                .as("no stale tenant A context leaks into the next checkout").isZero();
    }

    // ------------------------------------------------------------------ helpers

    private UUID seedPatient(UUID tenant) throws SQLException {
        UUID id = UUID.randomUUID();
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            setTenantLocal(c, tenant.toString());
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO patient (id, tenant_id, mrn, full_name, created_via, status) "
                            + "VALUES (?, ?, ?, ?, 'online', 'active')")) {
                ps.setObject(1, id);
                ps.setObject(2, tenant);
                ps.setString(3, "MRN-" + id.toString().substring(0, 8));
                ps.setString(4, "Pool Test");
                ps.executeUpdate();
            }
            c.commit();
        }
        return id;
    }

    private void setTenantLocal(Connection c, String tenant) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT set_config('app.current_tenant', ?, true)")) {
            ps.setString(1, tenant);
            ps.execute();
        }
    }

    private long countPatientById(UUID id, String tenant) throws SQLException {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            setTenantLocal(c, tenant);
            try (PreparedStatement ps = c.prepareStatement("SELECT count(*) FROM patient WHERE id = ?")) {
                ps.setObject(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    long count = rs.getLong(1);
                    c.rollback();
                    return count;
                }
            }
        }
    }

    private long countPatientByIdNoTenant(UUID id) throws SQLException {
        try (Connection c = dataSource.getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT count(*) FROM patient WHERE id = ?")) {
            ps.setObject(1, id); // deliberately NO set_config on this checkout
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    private String currentTenantSetting() throws SQLException {
        try (Connection c = dataSource.getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT current_setting('app.current_tenant', true)");
             ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getString(1);
        }
    }
}
