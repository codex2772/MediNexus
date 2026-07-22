package com.clinova.crypto;

import static org.assertj.core.api.Assertions.assertThat;

import com.clinova.AbstractPostgresIT;
import com.clinova.lead.LeadConversionService;
import com.clinova.lead.LeadConversionService.ConvertLeadCommand;
import com.clinova.lead.LeadService;
import com.clinova.lead.LeadService.CaptureLeadCommand;
import com.clinova.lead.LeadSource;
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
 * Proves the blind-index solution (ADR-0020 §4) actually works end-to-end, not just compiles: exact-phone
 * dedupe (ADR-0015) still links a converting lead to the existing patient — even though the patient's
 * stored phone is non-deterministic ciphertext that a {@code WHERE phone = ?} could never match.
 */
class PhoneDedupeAfterEncryptionTest extends AbstractPostgresIT {

    private static final UUID SYSTEM_ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000000");
    private static final String PHONE = "+919812345999";

    @Autowired
    private TenantProvisioningService tenants;
    @Autowired
    private PatientRegistrationService patients;
    @Autowired
    private LeadService leads;
    @Autowired
    private LeadConversionService conversion;
    @Autowired
    private DataSource dataSource;

    @Test
    void phone_match_dedupe_links_existing_patient_despite_encryption() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID facilityId = UUID.randomUUID();
        tenants.createOrganization(tenantId, null, "Dedupe Clinic");

        UUID existingPatientId;
        UUID convertedPatientId;
        TenantContext.set(tenantId, SYSTEM_ACTOR);
        try {
            existingPatientId = patients.register(new RegisterPatientCommand(
                    "Ravi Existing", PHONE, "male", LocalDate.of(1985, 1, 1), facilityId)).getId();

            UUID leadId = leads.capture(new CaptureLeadCommand(LeadSource.REFERRAL, "Ravi Lead",
                    PHONE, null, facilityId, null, null));
            convertedPatientId = conversion.convert(new ConvertLeadCommand(leadId, facilityId));
        } finally {
            TenantContext.clear();
        }

        assertThat(convertedPatientId)
                .as("dedupe linked to the existing patient via blind index (no duplicate created)")
                .isEqualTo(existingPatientId);

        // and the stored phone really is encrypted — so plain equality could not have matched
        assertThat(rawPhone(tenantId, existingPatientId)).startsWith("enc:").doesNotContain(PHONE);
    }

    private String rawPhone(UUID tenant, UUID patientId) throws Exception {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            try (PreparedStatement set = c.prepareStatement("SELECT set_config('app.current_tenant', ?, true)")) {
                set.setString(1, tenant.toString());
                set.execute();
            }
            try (PreparedStatement ps = c.prepareStatement("SELECT phone FROM patient WHERE id = ?")) {
                ps.setObject(1, patientId);
                try (ResultSet rs = ps.executeQuery()) {
                    String v = rs.next() ? rs.getString(1) : null;
                    c.rollback();
                    return v;
                }
            }
        }
    }
}
