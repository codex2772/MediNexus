package com.clinova.pharmacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.clinova.AbstractPostgresIT;
import com.clinova.encounter.EncounterService;
import com.clinova.encounter.EncounterService.CreateEncounterCommand;
import com.clinova.iam.UserProvisioningService;
import com.clinova.patient.PatientRegistrationService;
import com.clinova.patient.PatientRegistrationService.RegisterPatientCommand;
import com.clinova.pharmacy.DispenseService.DispenseCommand;
import com.clinova.pharmacy.DispenseService.DispenseLine;
import com.clinova.pharmacy.PharmacyService.AddMedicineCommand;
import com.clinova.pharmacy.PharmacyService.ReceiveStockCommand;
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
 * New tables, new proof (ADR-0025 Step 6) — the same raw-SQL, no-tenant-predicate isolation test every module
 * ships, run against {@code medicine}/{@code stock}/{@code dispense}/{@code dispense_record}/{@code
 * stock_receipt}. Queries go through the least-privilege {@code clinova_app} datasource, so only RLS can be
 * doing the filtering — a superuser would bypass RLS and make the test lie.
 */
class PharmacyRlsIsolationTest extends AbstractPostgresIT {

    private static final UUID SYSTEM_ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000000");

    @Autowired private TenantProvisioningService tenants;
    @Autowired private FacilityService facilities;
    @Autowired private PatientRegistrationService patients;
    @Autowired private UserProvisioningService users;
    @Autowired private EncounterService encounters;
    @Autowired private PharmacyService pharmacy;
    @Autowired private DispenseService dispenses;
    @Autowired private DataSource dataSource;

    @Test
    void pharmacy_tables_isolate_tenants_at_the_database() throws Exception {
        UUID tenantA = UUID.randomUUID();
        UUID tenantB = UUID.randomUUID();
        tenants.createOrganization(tenantA, null, "Pharma Tenant A");
        tenants.createOrganization(tenantB, null, "Pharma Tenant B");

        UUID facilityId = UUID.randomUUID();
        UUID doctorId = UUID.randomUUID();
        UUID medicineId;
        UUID stockReceiptId;
        UUID dispenseId;
        TenantContext.set(tenantA, SYSTEM_ACTOR);
        try {
            facilities.registerFacility(new RegisterFacilityCommand(facilityId, "Main", "27AAAAA0000A1Z5",
                    "A Pvt Ltd", "1 Rd", "27"));
            UUID patientId = patients.register(new RegisterPatientCommand("Pat", "+919800008001",
                    "male", LocalDate.of(1980, 1, 1), facilityId)).getId();
            users.createUser(doctorId, tenantA, facilityId, null, "dr@a.test", "Dr", "Doctor", "pw", SYSTEM_ACTOR);
            UUID encounterId = encounters.create(new CreateEncounterCommand(patientId, doctorId, facilityId, null,
                    null, null, null, null, null, null, null, "J06.9", "ibuprofen"));
            medicineId = pharmacy.addMedicine(new AddMedicineCommand("Ibuprofen", "tablet", "400 mg",
                    "3004", 12, true, 900));
            stockReceiptId = pharmacy.receiveStock(new ReceiveStockCommand(medicineId, facilityId, 50));
            dispenseId = dispenses.dispense(new DispenseCommand(encounterId, facilityId,
                    List.of(new DispenseLine(medicineId, 2))));
        } finally {
            TenantContext.clear();
        }

        // Tenant B cannot read any of A's pharmacy rows...
        assertThat(count(tenantB, "SELECT count(*) FROM medicine WHERE id = ?", medicineId)).isZero();
        assertThat(count(tenantB, "SELECT count(*) FROM stock WHERE medicine_id = ?", medicineId)).isZero();
        assertThat(count(tenantB, "SELECT count(*) FROM dispense WHERE id = ?", dispenseId)).isZero();
        assertThat(count(tenantB, "SELECT count(*) FROM dispense_record WHERE dispense_id = ?", dispenseId)).isZero();
        assertThat(count(tenantB, "SELECT count(*) FROM stock_receipt WHERE id = ?", stockReceiptId)).isZero();
        // ...but A sees its own.
        assertThat(count(tenantA, "SELECT count(*) FROM medicine WHERE id = ?", medicineId)).isEqualTo(1);
        assertThat(count(tenantA, "SELECT count(*) FROM stock WHERE medicine_id = ?", medicineId)).isEqualTo(1);
        assertThat(count(tenantA, "SELECT count(*) FROM dispense_record WHERE dispense_id = ?", dispenseId)).isEqualTo(1);

        // Write isolation on stock: B can't UPDATE A's stock, and can't INSERT a medicine owned by A (WITH CHECK).
        assertThat(update(tenantB, "UPDATE stock SET quantity = quantity + 999 WHERE medicine_id = ?", medicineId)).isZero();
        assertThatThrownBy(() -> insertMedicineOwnedBy(tenantB, tenantA))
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

    private void insertMedicineOwnedBy(UUID scope, UUID rowTenant) throws SQLException {
        asTenant(scope, c -> {
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO medicine "
                    + "(id, tenant_id, name, gst_rate_percent, taxable, unit_price_paise) "
                    + "VALUES (?, ?, 'Sneaky', 0, true, 0)")) {
                ps.setObject(1, UUID.randomUUID());
                ps.setObject(2, rowTenant);
                return ps.executeUpdate();
            }
        });
    }
}
