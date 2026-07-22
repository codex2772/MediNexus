package com.clinova.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.clinova.AbstractPostgresIT;
import com.clinova.iam.UserProvisioningService;
import com.clinova.patient.PatientRegistrationService;
import com.clinova.patient.PatientRegistrationService.RegisterPatientCommand;
import com.clinova.shared.TenantContext;
import com.clinova.tenant.FacilityService;
import com.clinova.tenant.FacilityService.RegisterFacilityCommand;
import com.clinova.tenant.TenantProvisioningService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Duration;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The money loop end-to-end (ADR-0016): a doctor completes an encounter → a DRAFT invoice is auto-created
 * → front-desk issues it and records payment to PAID. Proves (Step 6) every encounter and billing write
 * is audited, the derived paid-state, and (Step 5) the clinical/financial role separation.
 */
@AutoConfigureMockMvc
class MoneyLoopIntegrationTest extends AbstractPostgresIT {

    private static final UUID SYSTEM_ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000000");

    @Autowired
    private TenantProvisioningService tenants;
    @Autowired
    private UserProvisioningService users;
    @Autowired
    private PatientRegistrationService patients;
    @Autowired
    private FacilityService facilities;
    @Autowired
    private DataSource dataSource;
    @Autowired
    private MockMvc mvc;
    @Autowired
    private ObjectMapper json;

    private record Setup(UUID orgId, UUID facilityId, String slug, UUID doctorId, UUID patientId,
                         String doctorEmail, String receptionEmail, String password) {
    }

    @Test
    void encounter_completes_auto_drafts_an_invoice_and_front_desk_records_payment() throws Exception {
        Setup s = provision();
        UUID fac = s.facilityId();
        String doctor = login(s.slug(), s.doctorEmail(), s.password());
        String reception = login(s.slug(), s.receptionEmail(), s.password());

        // --- doctor documents + signs off an encounter ---
        String encBody = String.format("{\"patientId\":\"%s\",\"providerUserId\":\"%s\",\"facilityId\":\"%s\","
                + "\"bpSystolic\":120,\"bpDiastolic\":80,\"temperatureC\":37.2,"
                + "\"clinicalNotes\":\"sore throat\",\"diagnosisCode\":\"J06.9\",\"prescription\":\"paracetamol 500mg\"}",
                s.patientId(), s.doctorId(), fac);
        UUID encounterId = idOf(mvc.perform(authed(post("/api/encounters"), s.slug(), doctor).content(encBody))
                .andExpect(status().isCreated()));
        awaitAudit(s.orgId(), encounterId, "ENCOUNTER_CREATED");

        mvc.perform(authed(post("/api/encounters/" + encounterId + "/complete"), s.slug(), doctor)
                .content("{\"facilityId\":\"" + fac + "\"}")).andExpect(status().isNoContent());
        awaitAudit(s.orgId(), encounterId, "ENCOUNTER_COMPLETED");

        // --- a DRAFT invoice is auto-created (event-driven, ADR-0016) ---
        UUID invoiceId = await().atMost(Duration.ofSeconds(15))
                .until(() -> invoiceIdByEncounter(s.orgId(), encounterId), java.util.Objects::nonNull);
        awaitAudit(s.orgId(), invoiceId, "INVOICE_CREATED");

        // --- role separation (Step 5): clinical vs financial ---
        mvc.perform(authed(get("/api/invoices/" + invoiceId + "?facilityId=" + fac), s.slug(), doctor))
                .andExpect(status().isForbidden()); // DOCTOR cannot read billing
        mvc.perform(authed(post("/api/encounters"), s.slug(), reception).content(encBody))
                .andExpect(status().isForbidden()); // RECEPTIONIST cannot write clinical encounters

        // --- front desk reviews the draft: consultation fee only ---
        JsonNode draft = invoice(reception, s.slug(), invoiceId, fac);
        assertThat(draft.get("status").asText()).isEqualTo("DRAFT");
        assertThat(draft.get("totalPaise").asLong()).isEqualTo(50000);
        assertThat(draft.get("balancePaise").asLong()).isEqualTo(50000);

        // --- add a manual TAXABLE line (18% GST), then the DRAFT is not yet payable ---
        mvc.perform(authed(post("/api/invoices/" + invoiceId + "/line-items"), s.slug(), reception)
                .content("{\"description\":\"Procedure\",\"amountPaise\":20000,\"hsnSacCode\":\"9993\","
                        + "\"taxCategory\":\"TAXABLE\",\"gstRatePercent\":18,\"facilityId\":\"" + fac + "\"}"))
                .andExpect(status().isCreated());
        awaitAudit(s.orgId(), invoiceId, "INVOICE_LINE_ITEM_ADDED");
        mvc.perform(authed(post("/api/invoices/" + invoiceId + "/payments"), s.slug(), reception)
                .content("{\"amountPaise\":10000,\"method\":\"CASH\",\"facilityId\":\"" + fac + "\"}"))
                .andExpect(status().isConflict()); // DRAFT not payable

        // --- issue (the human checkpoint): assigns the legal number + snapshots GST ---
        mvc.perform(authed(post("/api/invoices/" + invoiceId + "/issue"), s.slug(), reception)
                .content("{\"facilityId\":\"" + fac + "\"}")).andExpect(status().isNoContent());
        awaitAudit(s.orgId(), invoiceId, "INVOICE_ISSUED");
        assertThat(auditNewStateInvoiceNumber(s.orgId(), invoiceId))
                .as("the issuance audit carries the assigned sequential number").isNotBlank();

        JsonNode issued = invoice(reception, s.slug(), invoiceId, fac);
        // consultation 50000 (exempt) + procedure 20000 (taxable @18% → GST 3600) → CGST 1800 + SGST 1800; total 73600
        assertThat(issued.get("invoiceNumber").asText()).startsWith("INV/");
        assertThat(issued.get("supplierGstin").asText()).isEqualTo("27AAAAA0000A1Z5");
        assertThat(issued.get("placeOfSupply").asText()).isEqualTo("27");
        assertThat(issued.get("cgstTotalPaise").asLong()).isEqualTo(1800);
        assertThat(issued.get("sgstTotalPaise").asLong()).isEqualTo(1800);
        assertThat(issued.get("totalPaise").asLong()).isEqualTo(73600);

        mvc.perform(authed(post("/api/invoices/" + invoiceId + "/payments"), s.slug(), reception)
                .content("{\"amountPaise\":30000,\"method\":\"CASH\",\"facilityId\":\"" + fac + "\"}"))
                .andExpect(status().isCreated());
        awaitAudit(s.orgId(), invoiceId, "PAYMENT_RECORDED");
        JsonNode partial = invoice(reception, s.slug(), invoiceId, fac);
        assertThat(partial.get("status").asText()).isEqualTo("PARTIALLY_PAID");
        assertThat(partial.get("balancePaise").asLong()).isEqualTo(43600);

        mvc.perform(authed(post("/api/invoices/" + invoiceId + "/payments"), s.slug(), reception)
                .content("{\"amountPaise\":43600,\"method\":\"UPI\",\"facilityId\":\"" + fac + "\"}"))
                .andExpect(status().isCreated());
        JsonNode paid = invoice(reception, s.slug(), invoiceId, fac);
        assertThat(paid.get("status").asText()).isEqualTo("PAID");
        assertThat(paid.get("balancePaise").asLong()).isZero();
    }

    private String auditNewStateInvoiceNumber(UUID tenant, UUID invoiceId) throws Exception {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            setTenant(c, tenant);
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT new_state->>'invoiceNumber' FROM audit_log WHERE entity_id = ? AND action = 'INVOICE_ISSUED'")) {
                ps.setObject(1, invoiceId);
                try (ResultSet rs = ps.executeQuery()) {
                    String number = rs.next() ? rs.getString(1) : null;
                    c.rollback();
                    return number;
                }
            }
        }
    }

    // ------------------------------------------------------------------ helpers

    private Setup provision() {
        UUID orgId = UUID.randomUUID();
        UUID facilityId = UUID.randomUUID();
        UUID doctorId = UUID.randomUUID();
        String slug = "money" + orgId.toString().substring(0, 8);
        String password = "pw-money";
        tenants.createOrganization(orgId, slug, "Money-loop Clinic");
        UUID patientId;
        TenantContext.set(orgId, SYSTEM_ACTOR);
        try {
            facilities.registerFacility(new RegisterFacilityCommand(facilityId, "Money Facility",
                    "27AAAAA0000A1Z5", "Money-loop Clinic Pvt Ltd", "1 Test Road, Pune", "27"));
            users.createUser(doctorId, orgId, facilityId, null, "doc@money.test", "Doc", "Doctor", password, SYSTEM_ACTOR);
            users.createUser(UUID.randomUUID(), orgId, facilityId, null, "rec@money.test", "Rec", "Receptionist", password, SYSTEM_ACTOR);
            patientId = patients.register(new RegisterPatientCommand("Money Patient", "+919000000009", "male", null, facilityId)).getId();
        } finally {
            TenantContext.clear();
        }
        return new Setup(orgId, facilityId, slug, doctorId, patientId, "doc@money.test", "rec@money.test", password);
    }

    private String login(String slug, String email, String password) throws Exception {
        String resp = mvc.perform(post("/api/auth/login").header("Host", slug + ".clinova.in")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(resp).get("accessToken").asText();
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder authed(
            org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder builder, String slug, String token) {
        return builder.header("Host", slug + ".clinova.in")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON);
    }

    private JsonNode invoice(String token, String slug, UUID invoiceId, UUID facilityId) throws Exception {
        String body = mvc.perform(authed(get("/api/invoices/" + invoiceId + "?facilityId=" + facilityId), slug, token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(body);
    }

    private UUID idOf(org.springframework.test.web.servlet.ResultActions actions) throws Exception {
        return UUID.fromString(json.readTree(actions.andReturn().getResponse().getContentAsString()).get("id").asText());
    }

    private void awaitAudit(UUID tenant, UUID entityId, String action) {
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(auditCount(tenant, entityId, action)).as(action + " audited").isEqualTo(1));
    }

    private long auditCount(UUID tenant, UUID entityId, String action) throws Exception {
        return scopedLong(tenant, c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT count(*) FROM audit_log WHERE entity_id = ? AND action = ?")) {
                ps.setObject(1, entityId);
                ps.setString(2, action);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getLong(1);
                }
            }
        });
    }

    private UUID invoiceIdByEncounter(UUID tenant, UUID encounterId) {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            setTenant(c, tenant);
            try (PreparedStatement ps = c.prepareStatement("SELECT id FROM invoice WHERE encounter_id = ?")) {
                ps.setObject(1, encounterId);
                try (ResultSet rs = ps.executeQuery()) {
                    UUID id = rs.next() ? rs.getObject("id", UUID.class) : null;
                    c.rollback();
                    return id;
                }
            }
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private interface Work {
        long run(Connection c) throws Exception;
    }

    private long scopedLong(UUID tenant, Work work) throws Exception {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            setTenant(c, tenant);
            try {
                return work.run(c);
            } finally {
                c.rollback();
            }
        }
    }

    private void setTenant(Connection c, UUID tenant) throws Exception {
        try (PreparedStatement ps = c.prepareStatement("SELECT set_config('app.current_tenant', ?, true)")) {
            ps.setString(1, tenant.toString());
            ps.execute();
        }
    }
}
