package com.clinova.pharmacy;

import static org.assertj.core.api.Assertions.assertThat;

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
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Overselling under real concurrency (ADR-0025 §2, Step 5) — the pharmacy analogue of the bed/slot races.
 * With exactly {@code STOCK} units on hand, N &gt; STOCK pharmacists dispense one unit each at the same instant:
 * exactly {@code STOCK} succeed, the rest get a clean 409 (InsufficientStock), and the stock ends at exactly
 * zero — NEVER negative. This is the atomic conditional {@code UPDATE … WHERE quantity >= :qty} doing the
 * compare-and-subtract in one statement (no @Version retry-loop), with {@code CHECK (quantity >= 0)} as the
 * structural backstop. Proven against real Postgres, not assumed.
 */
class PharmacyDispenseConcurrencyTest extends AbstractPostgresIT {

    private static final UUID SYSTEM_ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000000");
    private static final int STOCK = 5;
    private static final int CONTENDERS = 12;

    @Autowired private TenantProvisioningService tenants;
    @Autowired private FacilityService facilities;
    @Autowired private PatientRegistrationService patients;
    @Autowired private UserProvisioningService users;
    @Autowired private EncounterService encounters;
    @Autowired private PharmacyService pharmacy;
    @Autowired private DispenseService dispenses;
    @Autowired private DataSource dataSource;

    @Test
    void concurrent_dispenses_of_the_last_units_never_oversell() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID facilityId = UUID.randomUUID();
        UUID doctorId = UUID.randomUUID();
        tenants.createOrganization(tenantId, null, "Oversell Pharmacy");

        UUID encounterId;
        UUID medicineId;
        TenantContext.set(tenantId, SYSTEM_ACTOR);
        try {
            facilities.registerFacility(new RegisterFacilityCommand(facilityId, "Main", "27AAAAA0000A1Z5",
                    "Oversell Pharmacy Pvt Ltd", "1 Rd", "27"));
            UUID patientId = patients.register(new RegisterPatientCommand("Rx Patient", "+919800005001",
                    "male", LocalDate.of(1980, 1, 1), facilityId)).getId();
            users.createUser(doctorId, tenantId, facilityId, null, "dr@ph.test", "Dr", "Doctor", "pw", SYSTEM_ACTOR);
            encounterId = encounters.create(new CreateEncounterCommand(patientId, doctorId, facilityId, null, null,
                    null, null, null, null, null, null, "J06.9", "amoxicillin"));
            medicineId = pharmacy.addMedicine(new AddMedicineCommand("Amoxicillin", "capsule", "500 mg",
                    "3004", 12, true, 1200));
            pharmacy.receiveStock(new ReceiveStockCommand(medicineId, facilityId, STOCK)); // exactly STOCK on hand
        } finally {
            TenantContext.clear();
        }

        ExecutorService pool = Executors.newFixedThreadPool(CONTENDERS);
        CountDownLatch ready = new CountDownLatch(CONTENDERS);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger wins = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < CONTENDERS; i++) {
            futures.add(pool.submit(() -> {
                TenantContext.set(tenantId, SYSTEM_ACTOR);
                try {
                    ready.countDown();
                    go.await();
                    dispenses.dispense(new DispenseCommand(encounterId, facilityId,
                            List.of(new DispenseLine(medicineId, 1))));
                    wins.incrementAndGet();
                } catch (RuntimeException expected) {
                    conflicts.incrementAndGet(); // InsufficientStockException — lost the last-unit race
                } finally {
                    TenantContext.clear();
                }
                return null;
            }));
        }
        ready.await();
        go.countDown();
        for (Future<?> f : futures) {
            f.get();
        }
        pool.shutdown();

        assertThat(wins.get()).as("exactly the available units dispensed").isEqualTo(STOCK);
        assertThat(conflicts.get()).as("every over-the-limit dispense got a clean conflict").isEqualTo(CONTENDERS - STOCK);
        assertThat(stockQuantity(tenantId, medicineId, facilityId)).as("stock at exactly zero, never negative").isZero();
        assertThat(count(tenantId, "SELECT count(*) FROM dispense WHERE encounter_id = ?", encounterId))
                .as("exactly one dispense row per successful dispense").isEqualTo(STOCK);
    }

    private long stockQuantity(UUID t, UUID medicineId, UUID facilityId) throws Exception {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            setTenant(c, t);
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT quantity FROM stock WHERE medicine_id = ? AND facility_id = ?")) {
                ps.setObject(1, medicineId);
                ps.setObject(2, facilityId);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    long q = rs.getLong(1);
                    c.rollback();
                    return q;
                }
            }
        }
    }

    private long count(UUID t, String sql, UUID p) throws Exception {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            setTenant(c, t);
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                ps.setObject(1, p);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    long n = rs.getLong(1);
                    c.rollback();
                    return n;
                }
            }
        }
    }

    private void setTenant(Connection c, UUID t) throws Exception {
        try (PreparedStatement ps = c.prepareStatement("SELECT set_config('app.current_tenant', ?, true)")) {
            ps.setString(1, t.toString());
            ps.execute();
        }
    }
}
