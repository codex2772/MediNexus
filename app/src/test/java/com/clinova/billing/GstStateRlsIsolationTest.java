package com.clinova.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.clinova.AbstractPostgresIT;
import com.clinova.shared.TenantContext;
import com.clinova.tenant.FacilityService;
import com.clinova.tenant.FacilityService.RegisterFacilityCommand;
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
 * New GST state, new proof (Step 8): raw-SQL, no-tenant-predicate isolation on {@code facility} (holds
 * GSTIN) and {@code invoice_number_counter}. A counter leaking across tenants would be a real
 * correctness bug (cross-tenant number reuse), so it gets the same rigor as every prior module.
 */
class GstStateRlsIsolationTest extends AbstractPostgresIT {

    private static final UUID SYSTEM_ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000000");

    @Autowired
    private TenantProvisioningService tenants;
    @Autowired
    private FacilityService facilities;
    @Autowired
    private DataSource dataSource;

    @Test
    void facility_and_invoice_counter_isolate_tenants() throws SQLException {
        UUID tenantA = UUID.randomUUID();
        UUID tenantB = UUID.randomUUID();
        tenants.createOrganization(tenantA, null, "GST Tenant A");
        tenants.createOrganization(tenantB, null, "GST Tenant B");

        UUID facilityA = UUID.randomUUID();
        TenantContext.set(tenantA, SYSTEM_ACTOR);
        try {
            facilities.registerFacility(new RegisterFacilityCommand(facilityA, "A Facility",
                    "27AAAAA0000A1Z5", "A Clinic", "addr", "27"));
        } finally {
            TenantContext.clear();
        }
        seedCounter(tenantA, "27AAAAA0000A1Z5", "2026-2027");

        // facility isolation
        assertThat(count(tenantB, "SELECT count(*) FROM facility WHERE id = ?", facilityA))
                .as("tenant B cannot see A's facility/GSTIN").isZero();
        assertThat(count(tenantA, "SELECT count(*) FROM facility WHERE id = ?", facilityA)).isEqualTo(1);
        assertThatThrownBy(() -> insertFacility(tenantB, tenantA))
                .as("tenant B cannot INSERT a facility owned by A").isInstanceOf(SQLException.class);

        // counter isolation — cross-tenant read must be empty, cross-tenant write blocked
        assertThat(countCounter(tenantB)).as("tenant B sees none of A's invoice counters").isZero();
        assertThat(countCounter(tenantA)).as("tenant A sees its own counter").isEqualTo(1);
        assertThatThrownBy(() -> insertCounter(tenantB, tenantA))
                .as("tenant B cannot INSERT a counter owned by A").isInstanceOf(SQLException.class);
    }

    private void seedCounter(UUID tenant, String gstin, String fy) throws SQLException {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            setTenant(c, tenant);
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO invoice_number_counter (id, tenant_id, facility_gstin, financial_year, last_number) "
                            + "VALUES (?, ?, ?, ?, 1)")) {
                ps.setObject(1, UUID.randomUUID());
                ps.setObject(2, tenant);
                ps.setString(3, gstin);
                ps.setString(4, fy);
                ps.executeUpdate();
            }
            c.commit();
        }
    }

    private void setTenant(Connection c, UUID tenant) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT set_config('app.current_tenant', ?, true)")) {
            ps.setString(1, tenant.toString());
            ps.execute();
        }
    }

    private long count(UUID scope, String sql, UUID id) throws SQLException {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            setTenant(c, scope);
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                ps.setObject(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    long n = rs.getLong(1);
                    c.rollback();
                    return n;
                }
            }
        }
    }

    private long countCounter(UUID scope) throws SQLException {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            setTenant(c, scope);
            try (PreparedStatement ps = c.prepareStatement("SELECT count(*) FROM invoice_number_counter");
                 ResultSet rs = ps.executeQuery()) {
                rs.next();
                long n = rs.getLong(1);
                c.rollback();
                return n;
            }
        }
    }

    private void insertFacility(UUID scope, UUID rowTenant) throws SQLException {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            setTenant(c, scope);
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO facility (id, tenant_id, name) VALUES (?, ?, 'X')")) {
                ps.setObject(1, UUID.randomUUID());
                ps.setObject(2, rowTenant);
                ps.executeUpdate();
            }
            c.rollback();
        }
    }

    private void insertCounter(UUID scope, UUID rowTenant) throws SQLException {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            setTenant(c, scope);
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO invoice_number_counter (id, tenant_id, facility_gstin, financial_year, last_number) "
                            + "VALUES (?, ?, 'X', '2026-2027', 1)")) {
                ps.setObject(1, UUID.randomUUID());
                ps.setObject(2, rowTenant);
                ps.executeUpdate();
            }
            c.rollback();
        }
    }
}
