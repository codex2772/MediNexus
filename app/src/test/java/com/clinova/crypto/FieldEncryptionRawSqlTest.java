package com.clinova.crypto;

import static org.assertj.core.api.Assertions.assertThat;

import com.clinova.AbstractPostgresIT;
import com.clinova.billing.InvoiceService;
import com.clinova.encounter.EncounterClinicalRecord;
import com.clinova.encounter.EncounterService;
import com.clinova.encounter.EncounterService.CreateEncounterCommand;
import com.clinova.lead.LeadService;
import com.clinova.lead.LeadService.CaptureLeadCommand;
import com.clinova.lead.LeadSource;
import com.clinova.patient.PatientDirectory;
import com.clinova.patient.PatientRegistrationService;
import com.clinova.patient.PatientRegistrationService.RegisterPatientCommand;
import com.clinova.shared.TenantContext;
import com.clinova.tenant.TenantProvisioningService;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.LocalDate;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Proves field encryption actually protects against the ADR-0020 threat (Step 7): read the raw column
 * value via direct JDBC — bypassing JPA entirely, exactly as the RLS tests bypass app-layer trust — and
 * assert it is NOT the plaintext and not trivially derivable from it. This is the test that validates the
 * mechanism decision; if it fails, the plaintext is on disk.
 */
class FieldEncryptionRawSqlTest extends AbstractPostgresIT {

    private static final UUID SYSTEM_ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000000");
    private static final String NAME = "Asha Rao";
    private static final String PHONE = "+919812300777";

    @Autowired
    private TenantProvisioningService tenants;
    @Autowired
    private PatientRegistrationService patients;
    @Autowired
    private PatientDirectory patientDirectory;
    @Autowired
    private LeadService leads;
    @Autowired
    private EncounterService encounters;
    @Autowired
    private InvoiceService invoices;
    @Autowired
    private FieldCipher cipher;
    @Autowired
    private DataSource dataSource;

    @Test
    void pii_and_phi_columns_are_ciphertext_at_rest_but_readable_through_the_app() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID facilityId = UUID.randomUUID();
        tenants.createOrganization(tenantId, null, "Crypto Clinic");

        UUID patientId;
        UUID leadId;
        UUID encounterId;
        TenantContext.set(tenantId, SYSTEM_ACTOR);
        try {
            patientId = patients.register(new RegisterPatientCommand(
                    NAME, PHONE, "female", LocalDate.of(1990, 4, 12), facilityId)).getId();
            leadId = leads.capture(new CaptureLeadCommand(LeadSource.WEBSITE, "Lead Person",
                    "+919812300888", "lead@example.com", facilityId, null, null));
            encounterId = encounters.create(new CreateEncounterCommand(patientId, UUID.randomUUID(), facilityId,
                    null, null, null, null, null, null, null,
                    "acute sore throat, no fever", "J06.9", "paracetamol 500mg TDS"));
            invoices.createDraftFromEncounter(encounterId); // recipient_name = patient name (encrypted)
        } finally {
            TenantContext.clear();
        }

        // --- raw at-rest values are ciphertext, and don't contain the plaintext ---
        String rawName = raw(tenantId, "SELECT full_name FROM patient WHERE id = ?", patientId);
        String rawPhone = raw(tenantId, "SELECT phone FROM patient WHERE id = ?", patientId);
        String rawBidx = raw(tenantId, "SELECT phone_bidx FROM patient WHERE id = ?", patientId);
        assertThat(rawName).as("patient name is encrypted").startsWith("enc:").doesNotContain(NAME);
        assertThat(rawPhone).as("patient phone is encrypted").startsWith("enc:").doesNotContain(PHONE);
        assertThat(rawBidx).as("blind index is present but not the phone").isNotNull().isNotEqualTo(PHONE)
                .doesNotContain(PHONE);
        assertThat(rawBidx).as("blind index matches the deterministic HMAC of the phone")
                .isEqualTo(cipher.blindIndex(PHONE));

        assertThat(raw(tenantId, "SELECT contact_name FROM lead WHERE id = ?", leadId)).startsWith("enc:");
        assertThat(raw(tenantId, "SELECT contact_phone FROM lead WHERE id = ?", leadId)).startsWith("enc:");
        assertThat(raw(tenantId, "SELECT contact_email FROM lead WHERE id = ?", leadId)).startsWith("enc:");

        assertThat(raw(tenantId, "SELECT clinical_notes FROM encounter WHERE id = ?", encounterId))
                .as("clinical notes encrypted").startsWith("enc:").doesNotContain("sore throat");
        assertThat(raw(tenantId, "SELECT diagnosis_code FROM encounter WHERE id = ?", encounterId)).startsWith("enc:");
        assertThat(raw(tenantId, "SELECT prescription FROM encounter WHERE id = ?", encounterId))
                .startsWith("enc:").doesNotContain("paracetamol");

        String rawRecipient = raw(tenantId, "SELECT recipient_name FROM invoice WHERE encounter_id = ?", encounterId);
        assertThat(rawRecipient).as("invoice recipient name encrypted").startsWith("enc:").doesNotContain(NAME);

        // --- the app still reads plaintext transparently (round-trip) ---
        TenantContext.set(tenantId, SYSTEM_ACTOR);
        try {
            assertThat(patientDirectory.findPatientName(patientId)).contains(NAME);
            EncounterClinicalRecord view = encounters.viewClinicalRecord(encounterId, facilityId);
            assertThat(view.clinicalNotes()).isEqualTo("acute sore throat, no fever");
            assertThat(view.prescription()).isEqualTo("paracetamol 500mg TDS");
        } finally {
            TenantContext.clear();
        }
    }

    private String raw(UUID tenant, String sql, UUID param) throws Exception {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            try (PreparedStatement set = c.prepareStatement("SELECT set_config('app.current_tenant', ?, true)")) {
                set.setString(1, tenant.toString());
                set.execute();
            }
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                ps.setObject(1, param);
                try (ResultSet rs = ps.executeQuery()) {
                    String v = rs.next() ? rs.getString(1) : null;
                    c.rollback();
                    return v;
                }
            }
        }
    }
}
