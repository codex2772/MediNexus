package com.clinova.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.clinova.AbstractPostgresIT;
import com.clinova.billing.InvoiceService.AddLineItemCommand;
import com.clinova.billing.InvoiceService.InvoiceView;
import com.clinova.billing.TariffService.SetTariffCommand;
import com.clinova.iam.UserProvisioningService;
import com.clinova.ipd.AdmissionService;
import com.clinova.ipd.AdmissionService.AdmitCommand;
import com.clinova.ipd.AdmissionService.DischargeCommand;
import com.clinova.ipd.AdmissionService.TransferCommand;
import com.clinova.ipd.WardBedService;
import com.clinova.ipd.WardBedService.CreateBedCommand;
import com.clinova.ipd.WardBedService.CreateWardCommand;
import com.clinova.ipd.WardType;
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
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Discharge → inpatient invoice (ADR-0024), end to end: a GENERAL→ICU stay auto-drafts a bed-day invoice
 * with two differently-rated TAXABLE lines, and issuing it computes CGST/SGST correctly — the FIRST real
 * exercise of ADR-0017's taxable path (the consultation line is EXEMPT). A mixed invoice (taxable beds +
 * an exempt line) must total {@code lineTotal + ΣCGST + ΣSGST}. Proven, not assumed.
 */
class IpdBillingFlowIntegrationTest extends AbstractPostgresIT {

    private static final UUID SYSTEM_ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000000");
    private static final String GSTIN = "27AAAAA0000A1Z5";

    @Autowired private TenantProvisioningService tenants;
    @Autowired private FacilityService facilities;
    @Autowired private PatientRegistrationService patients;
    @Autowired private UserProvisioningService users;
    @Autowired private WardBedService wardBed;
    @Autowired private AdmissionService admissions;
    @Autowired private TariffService tariffs;
    @Autowired private InvoiceService invoices;
    @Autowired private DataSource dataSource;

    @Test
    void inpatient_stay_auto_drafts_a_taxable_bed_day_invoice_that_issues_with_correct_gst() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID facilityId = UUID.randomUUID();
        UUID doctorId = UUID.randomUUID();
        tenants.createOrganization(tenantId, null, "Billed Hospital");

        UUID admissionId;
        TenantContext.set(tenantId, SYSTEM_ACTOR);
        try {
            facilities.registerFacility(new RegisterFacilityCommand(facilityId, "Main", GSTIN,
                    "Billed Hospital Pvt Ltd", "1 Rd", "27"));
            UUID patientId = patients.register(new RegisterPatientCommand("Inpatient Roy", "+919800007001",
                    "male", LocalDate.of(1965, 1, 1), facilityId)).getId();
            users.createUser(doctorId, tenantId, facilityId, null, "dr@bill.test", "Dr", "Doctor", "pw", SYSTEM_ACTOR);

            // Explicit tariffs (TAXABLE) so amounts are deterministic and the table path is exercised.
            tariffs.setTariff(new SetTariffCommand(facilityId, WardType.GENERAL, 200_000, "996311", TaxCategory.TAXABLE, 12));
            tariffs.setTariff(new SetTariffCommand(facilityId, WardType.ICU, 800_000, "996311", TaxCategory.TAXABLE, 12));

            UUID genWard = wardBed.createWard(new CreateWardCommand(facilityId, null, "Gen", WardType.GENERAL));
            UUID icuWard = wardBed.createWard(new CreateWardCommand(facilityId, null, "ICU", WardType.ICU));
            UUID genBed = wardBed.createBed(new CreateBedCommand(genWard, "G-1", facilityId));
            UUID icuBed = wardBed.createBed(new CreateBedCommand(icuWard, "I-1", facilityId));

            admissionId = admissions.admit(new AdmitCommand(patientId, doctorId, genBed, facilityId, "obs"));
            admissions.transfer(new TransferCommand(admissionId, icuBed, facilityId));
            admissions.discharge(new DischargeCommand(admissionId, facilityId)); // async → auto-draft
        } finally {
            TenantContext.clear();
        }

        // The discharge listener drafts the inpatient invoice asynchronously.
        UUID invoiceId = await().atMost(Duration.ofSeconds(15)).until(() -> invoiceIdForAdmission(tenantId, admissionId),
                java.util.Objects::nonNull);

        TenantContext.set(tenantId, SYSTEM_ACTOR);
        try {
            InvoiceView draft = invoices.getView(invoiceId, facilityId);
            assertThat(draft.status()).isEqualTo("DRAFT");
            assertThat(draft.lineItems()).as("one bed-day line per ward-type segment").hasSize(2);
            // Two TAXABLE lines at different rates (per-ward-type, not averaged) — each 1 day here.
            assertThat(draft.lineItems()).allSatisfy(l -> assertThat(l.taxCategory()).isEqualTo("TAXABLE"));
            assertThat(draft.lineItems()).anySatisfy(l -> assertThat(l.taxableValuePaise()).isEqualTo(200_000));
            assertThat(draft.lineItems()).anySatisfy(l -> assertThat(l.taxableValuePaise()).isEqualTo(800_000));
            // The taxable split actually computes (never non-zero on the EXEMPT consultation path).
            assertThat(draft.cgstTotalPaise()).as("CGST computed for taxable beds").isEqualTo(60_000);
            assertThat(draft.sgstTotalPaise()).isEqualTo(60_000);

            // Mixed invoice: add an EXEMPT line; totals must still add up.
            invoices.addLineItem(new AddLineItemCommand(invoiceId, "Sundry (exempt)", 50_000, "9999",
                    TaxCategory.EXEMPT, 0, facilityId));
            String number = invoices.issue(invoiceId, facilityId);
            assertThat(number).startsWith("INV/");

            InvoiceView issued = invoices.getView(invoiceId, facilityId);
            assertThat(issued.status()).isEqualTo("ISSUED");
            assertThat(issued.lineTotalPaise()).isEqualTo(1_050_000);          // 200000 + 800000 + 50000
            assertThat(issued.cgstTotalPaise()).isEqualTo(60_000);             // only taxable beds
            assertThat(issued.sgstTotalPaise()).isEqualTo(60_000);
            assertThat(issued.totalPaise()).as("lineTotal + CGST + SGST").isEqualTo(1_170_000);
        } finally {
            TenantContext.clear();
        }

        // Audit: the inpatient invoice generation and the tariff writes rode the rail.
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            assertThat(auditCount(tenantId, invoiceId, "INVOICE_CREATED")).isEqualTo(1);
            assertThat(auditCountByAction(tenantId, "BED_DAY_TARIFF_SET")).isGreaterThanOrEqualTo(2);
        });
    }

    private UUID invoiceIdForAdmission(UUID tenant, UUID admissionId) {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            setTenant(c, tenant);
            try (PreparedStatement ps = c.prepareStatement("SELECT id FROM invoice WHERE admission_id = ?")) {
                ps.setObject(1, admissionId);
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

    private long auditCountByAction(UUID tenant, String action) throws Exception {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            setTenant(c, tenant);
            try (PreparedStatement ps = c.prepareStatement("SELECT count(*) FROM audit_log WHERE action = ?")) {
                ps.setString(1, action);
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
