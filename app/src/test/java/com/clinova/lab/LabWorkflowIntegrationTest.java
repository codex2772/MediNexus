package com.clinova.lab;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.clinova.AbstractPostgresIT;
import com.clinova.billing.InvoiceService;
import com.clinova.billing.InvoiceService.InvoiceView;
import com.clinova.encounter.EncounterService;
import com.clinova.encounter.EncounterService.CreateEncounterCommand;
import com.clinova.iam.UserProvisioningService;
import com.clinova.lab.LabCatalogService.AddTestCommand;
import com.clinova.lab.LabOrderService.AmendCommand;
import com.clinova.lab.LabOrderService.LabResultsView;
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
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Lab loop end to end (ADR-0026, Steps 4/6): add a test → doctor orders against an encounter → an EXEMPT
 * invoice auto-drafts (billing consumes {@code LabOrdered} + reads {@code LabDirectory}) → collect → result →
 * report → amend. Proves: the EXEMPT auto-draft path (diagnostic services), the versioned lifecycle, the
 * audited result read ({@code LAB_RESULT_VIEWED}), append-only amendments, every write audited, and — most
 * importantly — that the result value is CIPHERTEXT at rest and appears in NEITHER durable sink
 * (audit_log / event_publication), per ADR-0020/0021.
 */
class LabWorkflowIntegrationTest extends AbstractPostgresIT {

    private static final UUID SYSTEM_ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000000");
    // The actual finding — must be ciphertext at rest and never in any event/audit sink.
    private static final String RESULT_SENTINEL = "SENTINEL_hiv_reactive_do_not_leak";
    private static final String INTERP_SENTINEL = "SENTINEL_interp_urgent_referral";

    @Autowired private TenantProvisioningService tenants;
    @Autowired private FacilityService facilities;
    @Autowired private PatientRegistrationService patients;
    @Autowired private UserProvisioningService users;
    @Autowired private EncounterService encounters;
    @Autowired private LabCatalogService catalog;
    @Autowired private LabOrderService lab;
    @Autowired private InvoiceService invoices;
    @Autowired private DataSource dataSource;
    @Autowired private Flyway springFlyway;

    @Test
    void order_auto_drafts_an_exempt_invoice_then_result_report_amend_with_encrypted_audited_results() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID facilityId = UUID.randomUUID();
        UUID doctorId = UUID.randomUUID();
        tenants.createOrganization(tenantId, null, "Lab Clinic");

        UUID orderId;
        UUID testId;
        TenantContext.set(tenantId, doctorId);
        try {
            facilities.registerFacility(new RegisterFacilityCommand(facilityId, "Main", "27AAAAA0000A1Z5",
                    "Lab Clinic Pvt Ltd", "1 Rd", "27"));
            UUID patientId = patients.register(new RegisterPatientCommand("Lab Patient", "+919800007701",
                    "male", LocalDate.of(1975, 1, 1), facilityId)).getId();
            users.createUser(doctorId, tenantId, facilityId, null, "dr@lab.test", "Dr", "Doctor", "pw", SYSTEM_ACTOR);
            UUID encounterId = encounters.create(new CreateEncounterCommand(patientId, doctorId, facilityId, null,
                    null, null, null, null, null, null, "notes", "B20", "clinical rx"));

            // Diagnostic test — EXEMPT by default (taxable=false, 0%), the ADR-0026 §5 contrast with medicines.
            testId = catalog.addTest(new AddTestCommand("Complete Blood Count", "blood", "9993", 0, false, 30000));
            orderId = lab.order(new OrderCommand(encounterId, facilityId, List.of(testId)));
        } finally {
            TenantContext.clear();
        }

        // Billing auto-drafts the lab invoice asynchronously off LabOrdered (at order time, ADR-0026 §4).
        UUID invoiceId = await().atMost(Duration.ofSeconds(15))
                .until(() -> invoiceIdForLabOrder(tenantId, orderId), java.util.Objects::nonNull);

        TenantContext.set(tenantId, SYSTEM_ACTOR);
        try {
            InvoiceView draft = invoices.getView(invoiceId, facilityId);
            assertThat(draft.status()).isEqualTo("DRAFT");
            assertThat(draft.lineItems()).hasSize(1);
            assertThat(draft.lineItems().get(0).taxCategory()).as("diagnostic services EXEMPT").isEqualTo("EXEMPT");
            assertThat(draft.lineItems().get(0).taxableValuePaise()).isEqualTo(30000);
            assertThat(draft.lineItems().get(0).description()).isEqualTo("Complete Blood Count");

            String number = invoices.issue(invoiceId, facilityId);
            assertThat(number).startsWith("INV/");
            InvoiceView issued = invoices.getView(invoiceId, facilityId);
            // EXEMPT: no GST — total equals the line total, CGST/SGST both zero.
            assertThat(issued.cgstTotalPaise()).isZero();
            assertThat(issued.sgstTotalPaise()).isZero();
            assertThat(issued.totalPaise()).isEqualTo(30000);
        } finally {
            TenantContext.clear();
        }

        // --- the lab bench workflow: collect → result → report → amend ---
        TenantContext.set(tenantId, SYSTEM_ACTOR);
        try {
            lab.collectSample(orderId, facilityId);
            lab.resultOrder(new ResultCommand(orderId, facilityId, List.of(new ResultEntry(
                    testId, RESULT_SENTINEL, "index", "< 1.0 non-reactive", LabAbnormalFlag.CRITICAL, INTERP_SENTINEL))));
            lab.report(orderId, facilityId);

            // Audited read returns the DECRYPTED value in-flight.
            LabResultsView view = lab.viewResults(orderId, facilityId);
            assertThat(view.status()).isEqualTo("REPORTED");
            assertThat(view.results()).hasSize(1);
            assertThat(view.results().get(0).resultValue()).isEqualTo(RESULT_SENTINEL);
            assertThat(view.results().get(0).abnormalFlag()).isEqualTo(LabAbnormalFlag.CRITICAL);

            // A correction is a NEW appended row (ADR-0026 §1) — REPORTED stays REPORTED.
            lab.amendResult(new AmendCommand(orderId, facilityId, new ResultEntry(
                    testId, RESULT_SENTINEL + "_corrected", "index", "< 1.0", LabAbnormalFlag.ABNORMAL, "amended")));
            LabResultsView afterAmend = lab.viewResults(orderId, facilityId);
            assertThat(afterAmend.status()).as("amendment does not change REPORTED").isEqualTo("REPORTED");
            assertThat(afterAmend.results()).as("original + amendment both retained").hasSize(2);
        } finally {
            TenantContext.clear();
        }

        // Every write rode the audit rail (Step 6), incl. the read-audit for viewing results.
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            assertThat(auditCount(tenantId, testId, "LAB_TEST_ADDED")).isEqualTo(1);
            assertThat(auditCount(tenantId, orderId, "LAB_ORDERED")).isEqualTo(1);
            assertThat(auditCount(tenantId, orderId, "LAB_SAMPLE_COLLECTED")).isEqualTo(1);
            assertThat(auditCount(tenantId, orderId, "LAB_RESULTS_ENTERED")).isEqualTo(1);
            assertThat(auditCount(tenantId, orderId, "LAB_ORDER_REPORTED")).isEqualTo(1);
            assertThat(auditCount(tenantId, orderId, "LAB_RESULT_VIEWED")).isEqualTo(2); // two views above
            assertThat(auditCount(tenantId, orderId, "LAB_RESULT_AMENDED")).isEqualTo(1);
            assertThat(auditCount(tenantId, invoiceId, "INVOICE_CREATED")).isEqualTo(1);
        });

        // --- ADR-0020: the result value is CIPHERTEXT at rest (raw column read bypassing JPA) ---
        String rawValue = rawResultValue(tenantId, orderId);
        assertThat(rawValue).as("result_value is encrypted at rest").startsWith("enc:");
        assertThat(rawValue).doesNotContain(RESULT_SENTINEL);

        // --- ADR-0021: the value/interpretation appear in NEITHER durable sink ---
        for (String sentinel : List.of(RESULT_SENTINEL, INTERP_SENTINEL)) {
            assertThat(auditRowsContaining(tenantId, sentinel))
                    .as("audit_log must not contain the result value %s", sentinel).isZero();
            assertThat(eventPublicationMatches(sentinel))
                    .as("event_publication must not contain the result value %s", sentinel).isZero();
        }
    }

    private UUID invoiceIdForLabOrder(UUID tenant, UUID orderId) {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            setTenant(c, tenant);
            try (PreparedStatement ps = c.prepareStatement("SELECT id FROM invoice WHERE lab_order_id = ?")) {
                ps.setObject(1, orderId);
                try (ResultSet rs = ps.executeQuery()) {
                    UUID id = rs.next() ? rs.getObject(1, UUID.class) : null;
                    c.rollback();
                    return id;
                }
            }
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private String rawResultValue(UUID tenant, UUID orderId) throws Exception {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            setTenant(c, tenant);
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT result_value FROM lab_result WHERE order_id = ? AND is_amendment = false")) {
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

    private long auditCount(UUID tenant, UUID entityId, String action) throws Exception {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            setTenant(c, tenant);
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT count(*) FROM audit_log WHERE entity_id = ? AND action = ?")) {
                ps.setObject(1, entityId);
                ps.setString(2, action);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    long n = rs.getLong(1);
                    c.rollback();
                    return n;
                }
            }
        }
    }

    private long auditRowsContaining(UUID tenant, String needle) throws Exception {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            setTenant(c, tenant);
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT count(*) FROM audit_log WHERE new_state::text LIKE ?")) {
                ps.setString(1, "%" + needle + "%");
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    long n = rs.getLong(1);
                    c.rollback();
                    return n;
                }
            }
        }
    }

    /** event_publication is framework infra (no RLS) — read via the owner datasource. */
    private long eventPublicationMatches(String sentinel) throws Exception {
        DataSource owner = springFlyway.getConfiguration().getDataSource();
        try (Connection c = owner.getConnection();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT count(*) FROM event_publication WHERE serialized_event LIKE ?")) {
            ps.setString(1, "%" + sentinel + "%");
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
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
