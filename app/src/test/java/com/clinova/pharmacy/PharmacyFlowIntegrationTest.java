package com.clinova.pharmacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.clinova.AbstractPostgresIT;
import com.clinova.billing.InvoiceService;
import com.clinova.billing.InvoiceService.InvoiceView;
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
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Pharmacy loop end to end (ADR-0025, Steps 4/6): add a medicine → receive stock → dispense against a
 * completed encounter's (free-text) prescription → a DRAFT invoice with a TAXABLE medicine line is
 * auto-created (billing consumes {@code MedicinesDispensed} + reads {@code PharmacyDirectory}), and issuing it
 * computes CGST/SGST on the medicine. Also proves stock decremented, every write audited, and — critically —
 * that NO clinical free-text (the prescription) leaks into any event or audit row (ADR-0021).
 */
class PharmacyFlowIntegrationTest extends AbstractPostgresIT {

    private static final UUID SYSTEM_ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000000");
    // A distinctive clinical free-text marker planted on the encounter; it must NEVER surface in audit/events.
    private static final String RX_SENTINEL = "SENTINEL_zidovudine_for_hiv_do_not_leak";

    @Autowired private TenantProvisioningService tenants;
    @Autowired private FacilityService facilities;
    @Autowired private PatientRegistrationService patients;
    @Autowired private UserProvisioningService users;
    @Autowired private EncounterService encounters;
    @Autowired private PharmacyService pharmacy;
    @Autowired private DispenseService dispenses;
    @Autowired private InvoiceService invoices;
    @Autowired private DataSource dataSource;

    @Test
    void dispense_auto_drafts_a_taxable_invoice_issues_with_gst_and_leaks_no_clinical_pii() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID facilityId = UUID.randomUUID();
        UUID doctorId = UUID.randomUUID();
        tenants.createOrganization(tenantId, null, "Pharma Clinic");

        UUID dispenseId;
        UUID medicineId;
        UUID stockReceiptId;
        UUID encounterId;
        TenantContext.set(tenantId, SYSTEM_ACTOR);
        try {
            facilities.registerFacility(new RegisterFacilityCommand(facilityId, "Main", "27AAAAA0000A1Z5",
                    "Pharma Clinic Pvt Ltd", "1 Rd", "27"));
            UUID patientId = patients.register(new RegisterPatientCommand("Med Patient", "+919800006001",
                    "male", LocalDate.of(1975, 1, 1), facilityId)).getId();
            users.createUser(doctorId, tenantId, facilityId, null, "dr@pharma.test", "Dr", "Doctor", "pw", SYSTEM_ACTOR);

            // The prescription is free-text clinical content (encrypted at rest) carrying the sentinel.
            encounterId = encounters.create(new CreateEncounterCommand(patientId, doctorId, facilityId, null, null,
                    null, null, null, null, null, "notes", "B20", RX_SENTINEL));
            encounters.complete(encounterId, facilityId);

            // Catalog: Paracetamol @ ₹15.00/unit, TAXABLE 12% GST.
            medicineId = pharmacy.addMedicine(new AddMedicineCommand("Paracetamol", "tablet", "500 mg",
                    "3004", 12, true, 1500));
            stockReceiptId = pharmacy.receiveStock(new ReceiveStockCommand(medicineId, facilityId, 100));

            // Pharmacist dispenses 3 units against the prescription's encounter (references it, doesn't read Rx).
            dispenseId = dispenses.dispense(new DispenseCommand(encounterId, facilityId,
                    List.of(new DispenseLine(medicineId, 3))));
        } finally {
            TenantContext.clear();
        }

        // Billing auto-drafts the pharmacy invoice asynchronously off MedicinesDispensed.
        UUID invoiceId = await().atMost(Duration.ofSeconds(15))
                .until(() -> invoiceIdForDispense(tenantId, dispenseId), java.util.Objects::nonNull);

        TenantContext.set(tenantId, SYSTEM_ACTOR);
        try {
            InvoiceView draft = invoices.getView(invoiceId, facilityId);
            assertThat(draft.status()).isEqualTo("DRAFT");
            assertThat(draft.lineItems()).as("one line per dispensed medicine").hasSize(1);
            assertThat(draft.lineItems().get(0).taxCategory()).isEqualTo("TAXABLE");
            assertThat(draft.lineItems().get(0).taxableValuePaise()).as("3 × ₹15.00").isEqualTo(4500);
            assertThat(draft.lineItems().get(0).description()).as("catalog description, not patient data")
                    .isEqualTo("Paracetamol 500 mg tablet");

            String number = invoices.issue(invoiceId, facilityId);
            assertThat(number).startsWith("INV/");

            InvoiceView issued = invoices.getView(invoiceId, facilityId);
            assertThat(issued.status()).isEqualTo("ISSUED");
            // 4500 taxable @12% → GST 540 → CGST 270 + SGST 270 → total 5040.
            assertThat(issued.cgstTotalPaise()).isEqualTo(270);
            assertThat(issued.sgstTotalPaise()).isEqualTo(270);
            assertThat(issued.totalPaise()).isEqualTo(5040);
        } finally {
            TenantContext.clear();
        }

        // Stock decremented 100 → 97 (never re-looked-up; the invoice used the snapshot price).
        assertThat(stockQuantity(tenantId, medicineId, facilityId)).isEqualTo(97);

        // Every pharmacy write rode the audit rail (Step 6), plus the auto-created invoice.
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            assertThat(auditCount(tenantId, medicineId, "MEDICINE_ADDED")).isEqualTo(1);
            assertThat(auditCount(tenantId, stockReceiptId, "STOCK_RECEIVED")).isEqualTo(1);
            assertThat(auditCount(tenantId, dispenseId, "MEDICINES_DISPENSED")).isEqualTo(1);
            assertThat(auditCount(tenantId, invoiceId, "INVOICE_CREATED")).isEqualTo(1);
        });

        // ADR-0021: the clinical prescription free-text must appear in NO audit row's snapshot for this tenant.
        assertThat(auditRowsContaining(tenantId, RX_SENTINEL))
                .as("no clinical free-text leaked into the audit trail").isZero();
    }

    private UUID invoiceIdForDispense(UUID tenant, UUID dispenseId) {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            setTenant(c, tenant);
            try (PreparedStatement ps = c.prepareStatement("SELECT id FROM invoice WHERE dispense_id = ?")) {
                ps.setObject(1, dispenseId);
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

    private void setTenant(Connection c, UUID t) throws Exception {
        try (PreparedStatement ps = c.prepareStatement("SELECT set_config('app.current_tenant', ?, true)")) {
            ps.setString(1, t.toString());
            ps.execute();
        }
    }
}
