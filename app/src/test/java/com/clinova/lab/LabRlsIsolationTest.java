package com.clinova.lab;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.clinova.AbstractPostgresIT;
import com.clinova.encounter.EncounterService;
import com.clinova.encounter.EncounterService.CreateEncounterCommand;
import com.clinova.iam.UserProvisioningService;
import com.clinova.lab.LabCatalogService.AddTestCommand;
import com.clinova.lab.LabOrderService.OrderCommand;
import com.clinova.lab.LabOrderService.ResultCommand;
import com.clinova.lab.LabOrderService.ResultEntry;
import com.clinova.patient.PatientRegistrationService;
import com.clinova.patient.PatientRegistrationService.RegisterPatientCommand;
import com.clinova.shared.TenantContext;
import com.clinova.tenant.FacilityService;
import com.clinova.tenant.FacilityService.RegisterFacilityCommand;
import com.clinova.tenant.TenantProvisioningService;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * New tables, new proof (ADR-0026 Step 6) — the same raw-SQL, no-tenant-predicate isolation test every module
 * ships, run against {@code lab_test}/{@code lab_order}/{@code lab_order_item}/{@code lab_result}. Queries go
 * through the least-privilege {@code clinova_app} datasource, so only RLS can be doing the filtering.
 */
class LabRlsIsolationTest extends AbstractPostgresIT {

    private static final UUID SYSTEM_ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000000");

    @Autowired private TenantProvisioningService tenants;
    @Autowired private FacilityService facilities;
    @Autowired private PatientRegistrationService patients;
    @Autowired private UserProvisioningService users;
    @Autowired private EncounterService encounters;
    @Autowired private LabCatalogService catalog;
    @Autowired private LabOrderService lab;
    @Autowired private DataSource dataSource;

    @Test
    void lab_tables_isolate_tenants_at_the_database() throws Exception {
        UUID tenantA = UUID.randomUUID();
        UUID tenantB = UUID.randomUUID();
        tenants.createOrganization(tenantA, null, "Lab Tenant A");
        tenants.createOrganization(tenantB, null, "Lab Tenant B");

        UUID facilityId = UUID.randomUUID();
        UUID doctorId = UUID.randomUUID();
        UUID testId;
        UUID orderId;
        TenantContext.set(tenantA, doctorId);
        try {
            facilities.registerFacility(new RegisterFacilityCommand(facilityId, "Main", "27AAAAA0000A1Z5",
                    "A Pvt Ltd", "1 Rd", "27"));
            UUID patientId = patients.register(new RegisterPatientCommand("Pat", "+919800008801",
                    "male", LocalDate.of(1980, 1, 1), facilityId)).getId();
            users.createUser(doctorId, tenantA, facilityId, null, "dr@a.test", "Dr", "Doctor", "pw", SYSTEM_ACTOR);
            UUID encounterId = encounters.create(new CreateEncounterCommand(patientId, doctorId, facilityId, null,
                    null, null, null, null, null, null, null, "B20", "rx"));
            testId = catalog.addTest(new AddTestCommand("CBC", "blood", "9993", 0, false, 30000));
            orderId = lab.order(new OrderCommand(encounterId, facilityId, List.of(testId)));
            lab.collectSample(orderId, facilityId);
            lab.resultOrder(new ResultCommand(orderId, facilityId,
                    List.of(new ResultEntry(testId, "positive", "index", null, LabAbnormalFlag.ABNORMAL, null))));
        } finally {
            TenantContext.clear();
        }

        // Tenant B cannot read any of A's lab rows...
        assertThat(count(tenantB, "SELECT count(*) FROM lab_test WHERE id = ?", testId)).isZero();
        assertThat(count(tenantB, "SELECT count(*) FROM lab_order WHERE id = ?", orderId)).isZero();
        assertThat(count(tenantB, "SELECT count(*) FROM lab_order_item WHERE order_id = ?", orderId)).isZero();
        assertThat(count(tenantB, "SELECT count(*) FROM lab_result WHERE order_id = ?", orderId)).isZero();
        // ...but A sees its own.
        assertThat(count(tenantA, "SELECT count(*) FROM lab_order WHERE id = ?", orderId)).isEqualTo(1);
        assertThat(count(tenantA, "SELECT count(*) FROM lab_result WHERE order_id = ?", orderId)).isEqualTo(1);

        // Write isolation: B can't UPDATE A's order, and can't INSERT a lab test owned by A (WITH CHECK).
        assertThat(update(tenantB, "UPDATE lab_order SET status = 'CANCELLED' WHERE id = ?", orderId)).isZero();
        assertThatThrownBy(() -> insertTestOwnedBy(tenantB, tenantA))
                .as("WITH CHECK violation").isInstanceOf(SQLException.class);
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

    private long count(UUID scope, String sql, UUID param) throws SQLException {
        return asTenant(scope, c -> {
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                ps.setObject(1, param);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getLong(1);
                }
            }
        });
    }

    private int update(UUID scope, String sql, UUID param) throws SQLException {
        return asTenant(scope, c -> {
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                ps.setObject(1, param);
                return ps.executeUpdate();
            }
        });
    }

    private void insertTestOwnedBy(UUID scope, UUID rowTenant) throws SQLException {
        asTenant(scope, c -> {
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO lab_test "
                    + "(id, tenant_id, name, gst_rate_percent, taxable, unit_price_paise) "
                    + "VALUES (?, ?, 'Sneaky', 0, false, 0)")) {
                ps.setObject(1, UUID.randomUUID());
                ps.setObject(2, rowTenant);
                return ps.executeUpdate();
            }
        });
    }
}
