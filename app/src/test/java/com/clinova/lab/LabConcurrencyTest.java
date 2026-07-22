package com.clinova.lab;

import static org.assertj.core.api.Assertions.assertThat;

import com.clinova.AbstractPostgresIT;
import com.clinova.billing.InvoiceService;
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
 * Lab concurrency proofs (ADR-0026 Step 5), same rigor as IPD/Pharmacy:
 * <ol>
 *   <li><b>Status-transition race</b> — N technicians result the SAME collected order at once; exactly one
 *       wins the versioned {@code COLLECTED → RESULTED} transition (the rest 409), and exactly one result set
 *       persists. The DB rejects the second writer (like ADR-0023's bed transitions).</li>
 *   <li><b>Billing idempotency</b> — many concurrent + redelivered {@code createDraftFromLabOrder} calls at
 *       one order yield exactly one invoice ({@code unique(lab_order_id)}).</li>
 * </ol>
 */
class LabConcurrencyTest extends AbstractPostgresIT {

    private static final UUID SYSTEM_ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000000");
    private static final int CONTENDERS = 12;

    @Autowired private TenantProvisioningService tenants;
    @Autowired private FacilityService facilities;
    @Autowired private PatientRegistrationService patients;
    @Autowired private UserProvisioningService users;
    @Autowired private EncounterService encounters;
    @Autowired private LabCatalogService catalog;
    @Autowired private LabOrderService lab;
    @Autowired private InvoiceService invoices;
    @Autowired private DataSource dataSource;

    @Test
    void concurrent_resulting_of_one_order_has_exactly_one_winner() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID facilityId = UUID.randomUUID();
        UUID doctorId = UUID.randomUUID();
        tenants.createOrganization(tenantId, null, "Lab Race Clinic");

        UUID orderId;
        UUID testId;
        TenantContext.set(tenantId, doctorId);
        try {
            facilities.registerFacility(new RegisterFacilityCommand(facilityId, "Main", "27AAAAA0000A1Z5",
                    "Race Pvt Ltd", "1 Rd", "27"));
            UUID patientId = patients.register(new RegisterPatientCommand("P", "+919800007801",
                    "male", LocalDate.of(1980, 1, 1), facilityId)).getId();
            users.createUser(doctorId, tenantId, facilityId, null, "dr@labrace.test", "Dr", "Doctor", "pw", SYSTEM_ACTOR);
            UUID encounterId = encounters.create(new CreateEncounterCommand(patientId, doctorId, facilityId, null,
                    null, null, null, null, null, null, null, "B20", "rx"));
            testId = catalog.addTest(new AddTestCommand("CBC", "blood", "9993", 0, false, 30000));
            orderId = lab.order(new OrderCommand(encounterId, facilityId, List.of(testId)));
            lab.collectSample(orderId, facilityId);
        } finally {
            TenantContext.clear();
        }

        UUID theTest = testId;
        UUID theOrder = orderId;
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
                    lab.resultOrder(new ResultCommand(theOrder, facilityId,
                            List.of(new ResultEntry(theTest, "positive", "index", null, LabAbnormalFlag.ABNORMAL, null))));
                    wins.incrementAndGet();
                } catch (RuntimeException expected) {
                    conflicts.incrementAndGet(); // lost the @Version race, or saw it already RESULTED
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

        assertThat(wins.get()).as("exactly one technician resulted the order").isEqualTo(1);
        assertThat(conflicts.get()).as("the rest got a clean conflict").isEqualTo(CONTENDERS - 1);
        assertThat(status(tenantId, orderId)).as("order ends RESULTED").isEqualTo("RESULTED");
        assertThat(count(tenantId, "SELECT count(*) FROM lab_result WHERE order_id = ?", orderId))
                .as("exactly one result set persisted (losers rolled back)").isEqualTo(1);
    }

    @Test
    void concurrent_invoice_generation_yields_exactly_one_invoice() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID facilityId = UUID.randomUUID();
        tenants.createOrganization(tenantId, null, "Lab Idem Clinic");

        UUID patientId;
        TenantContext.set(tenantId, SYSTEM_ACTOR);
        try {
            facilities.registerFacility(new RegisterFacilityCommand(facilityId, "Main", "27AAAAA0000A1Z5",
                    "Idem Pvt Ltd", "1 Rd", "27"));
            patientId = patients.register(new RegisterPatientCommand("P", "+919800007901",
                    "male", LocalDate.of(1980, 1, 1), facilityId)).getId();
        } finally {
            TenantContext.clear();
        }

        // Build a lab order + billable item directly (bypassing the LabOrdered event) so we race the generator
        // itself, not the listener — exactly the technique of IpdBillingIdempotencyTest.
        UUID orderId = UUID.randomUUID();
        raw(tenantId, "INSERT INTO lab_order (id, tenant_id, facility_id, encounter_id, patient_id, "
                + "ordering_doctor_user_id, status, ordered_at) VALUES ('" + orderId + "', '" + tenantId + "', '"
                + facilityId + "', '" + UUID.randomUUID() + "', '" + patientId + "', '" + UUID.randomUUID()
                + "', 'ORDERED', now())");
        raw(tenantId, "INSERT INTO lab_order_item (id, tenant_id, order_id, test_id, line_description, "
                + "unit_price_paise, hsn_sac_code, gst_rate_percent, taxable) VALUES ('" + UUID.randomUUID() + "', '"
                + tenantId + "', '" + orderId + "', '" + UUID.randomUUID() + "', 'CBC', 30000, '9993', 0, false)");

        ExecutorService pool = Executors.newFixedThreadPool(CONTENDERS);
        CountDownLatch ready = new CountDownLatch(CONTENDERS);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < CONTENDERS; i++) {
            futures.add(pool.submit(() -> {
                TenantContext.set(tenantId, SYSTEM_ACTOR);
                try {
                    ready.countDown();
                    go.await();
                    invoices.createDraftFromLabOrder(orderId);
                } catch (RuntimeException expected) {
                    // DataIntegrityViolationException — lost the unique(lab_order_id) race; idempotent.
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

        assertThat(count(tenantId, "SELECT count(*) FROM invoice WHERE lab_order_id = ?", orderId))
                .as("exactly one lab invoice under concurrency").isEqualTo(1);

        // Sequential redelivery too: further calls create nothing new.
        TenantContext.set(tenantId, SYSTEM_ACTOR);
        try {
            invoices.createDraftFromLabOrder(orderId);
            invoices.createDraftFromLabOrder(orderId);
        } finally {
            TenantContext.clear();
        }
        assertThat(count(tenantId, "SELECT count(*) FROM invoice WHERE lab_order_id = ?", orderId))
                .as("still one after redelivery").isEqualTo(1);
    }

    private String status(UUID t, UUID orderId) throws Exception {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            setTenant(c, t);
            try (PreparedStatement ps = c.prepareStatement("SELECT status FROM lab_order WHERE id = ?")) {
                ps.setObject(1, orderId);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    String v = rs.getString(1);
                    c.rollback();
                    return v;
                }
            }
        }
    }

    private void raw(UUID tenant, String sql) throws Exception {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            setTenant(c, tenant);
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                ps.executeUpdate();
            }
            c.commit();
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
