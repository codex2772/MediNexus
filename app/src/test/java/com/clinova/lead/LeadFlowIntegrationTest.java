package com.clinova.lead;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.clinova.AbstractPostgresIT;
import com.clinova.iam.UserProvisioningService;
import com.clinova.shared.TenantContext;
import com.clinova.tenant.TenantProvisioningService;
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
 * Lead funnel end-to-end (ADR-0015): capture → status → contact-log → convert, all through the real
 * auth path. Proves (Step 7) every Lead-aggregate write is audited, (Step 5) the exact-phone dedupe
 * behaviour on conversion, and the RBAC decision (DOCTOR cannot manage leads).
 */
@AutoConfigureMockMvc
class LeadFlowIntegrationTest extends AbstractPostgresIT {

    private static final UUID SYSTEM_ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000000");

    @Autowired
    private TenantProvisioningService tenants;
    @Autowired
    private UserProvisioningService users;
    @Autowired
    private com.clinova.crypto.FieldCipher fieldCipher;
    @Autowired
    private DataSource dataSource;
    @Autowired
    private MockMvc mvc;
    @Autowired
    private ObjectMapper json;

    private record Fixture(UUID orgId, UUID facilityId, String slug, String email, String password) {
    }

    @Test
    void capture_status_and_conversion_are_each_audited_and_convert_is_idempotent() throws Exception {
        Fixture f = provision("Receptionist");
        String token = login(f);
        UUID fac = f.facilityId();

        UUID leadId = idFrom(perform(f, token, post("/api/leads"),
                "{\"source\":\"WEBSITE\",\"contactName\":\"Neha\",\"contactPhone\":\"+919811100001\",\"facilityId\":\"" + fac + "\"}")
                .andExpect(status().isCreated()));
        awaitAudit(f.orgId(), leadId, "LEAD_CAPTURED");

        perform(f, token, post("/api/leads/" + leadId + "/status"),
                "{\"status\":\"CONTACTED\",\"facilityId\":\"" + fac + "\"}").andExpect(status().isNoContent());
        awaitAudit(f.orgId(), leadId, "LEAD_STATUS_CHANGED");

        perform(f, token, post("/api/leads/" + leadId + "/contact-log"),
                "{\"channel\":\"PHONE\",\"note\":\"left voicemail\",\"facilityId\":\"" + fac + "\"}")
                .andExpect(status().isCreated());

        // Convert — no existing patient with this phone -> a new patient is created.
        UUID patientId = UUID.fromString(json.readTree(perform(f, token, post("/api/leads/" + leadId + "/convert"),
                "{\"facilityId\":\"" + fac + "\"}").andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString()).get("patientId").asText());
        awaitAudit(f.orgId(), leadId, "LEAD_CONVERTED");
        assertThat(patientCountByPhone(f.orgId(), "+919811100001")).as("a new patient was created").isEqualTo(1);

        // Converting again is a conflict (already converted).
        perform(f, token, post("/api/leads/" + leadId + "/convert"),
                "{\"facilityId\":\"" + fac + "\"}").andExpect(status().isConflict());
        assertThat(patientId).isNotNull();
    }

    @Test
    void conversion_dedupes_to_existing_patient_by_exact_phone() throws Exception {
        Fixture f = provision("Receptionist");
        String token = login(f);
        UUID fac = f.facilityId();
        String phone = "+919822200002";

        // Pre-existing patient with this phone (registered directly).
        UUID existingPatient = UUID.fromString(json.readTree(perform(f, token, post("/api/patients"),
                "{\"fullName\":\"Existing Pat\",\"phone\":\"" + phone + "\",\"facilityId\":\"" + fac + "\"}")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).get("id").asText());

        // A lead with the SAME phone.
        UUID leadId = idFrom(perform(f, token, post("/api/leads"),
                "{\"source\":\"REFERRAL\",\"contactName\":\"Same Phone\",\"contactPhone\":\"" + phone + "\",\"facilityId\":\"" + fac + "\"}")
                .andExpect(status().isCreated()));

        // Convert -> links to the existing patient, no duplicate created.
        UUID convertedTo = UUID.fromString(json.readTree(perform(f, token, post("/api/leads/" + leadId + "/convert"),
                "{\"facilityId\":\"" + fac + "\"}").andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString()).get("patientId").asText());

        assertThat(convertedTo).as("linked to the existing patient, not a new one").isEqualTo(existingPatient);
        assertThat(patientCountByPhone(f.orgId(), phone)).as("no duplicate patient created").isEqualTo(1);
    }

    @Test
    void doctor_cannot_manage_leads() throws Exception {
        Fixture f = provision("Doctor");
        String token = login(f);
        perform(f, token, post("/api/leads"),
                "{\"source\":\"WALK_IN\",\"contactName\":\"X\",\"facilityId\":\"" + f.facilityId() + "\"}")
                .andExpect(status().isForbidden());
    }

    // ------------------------------------------------------------------ helpers

    private Fixture provision(String role) {
        UUID orgId = UUID.randomUUID();
        UUID facilityId = UUID.randomUUID();
        String slug = "lead" + orgId.toString().substring(0, 8);
        String email = role.toLowerCase() + "@lead.test";
        String password = "pw-" + email;
        tenants.createOrganization(orgId, slug, "Lead Clinic " + role);
        TenantContext.set(orgId, SYSTEM_ACTOR);
        try {
            users.createUser(UUID.randomUUID(), orgId, facilityId, null, email, "Staff", role, password, SYSTEM_ACTOR);
        } finally {
            TenantContext.clear();
        }
        return new Fixture(orgId, facilityId, slug, email, password);
    }

    private String login(Fixture f) throws Exception {
        String resp = mvc.perform(post("/api/auth/login").header("Host", f.slug() + ".clinova.in")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + f.email() + "\",\"password\":\"" + f.password() + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(resp).get("accessToken").asText();
    }

    private org.springframework.test.web.servlet.ResultActions perform(
            Fixture f, String token, org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder builder,
            String body) throws Exception {
        return mvc.perform(builder
                .header("Host", f.slug() + ".clinova.in")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private UUID idFrom(org.springframework.test.web.servlet.ResultActions actions) throws Exception {
        return UUID.fromString(json.readTree(actions.andReturn().getResponse().getContentAsString()).get("id").asText());
    }

    private void awaitAudit(UUID tenant, UUID entityId, String action) {
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(auditCount(tenant, entityId, action)).as(action + " audited").isEqualTo(1));
    }

    private long auditCount(UUID tenant, UUID entityId, String action) throws Exception {
        return scoped(tenant, c -> {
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

    private long patientCountByPhone(UUID tenant, String phone) throws Exception {
        // phone is encrypted at rest (ADR-0020) — count via the deterministic blind index, not plaintext.
        return scoped(tenant, c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT count(*) FROM patient WHERE phone_bidx = ?")) {
                ps.setString(1, fieldCipher.blindIndex(phone));
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getLong(1);
                }
            }
        });
    }

    private interface Work {
        long run(Connection c) throws Exception;
    }

    private long scoped(UUID tenant, Work work) throws Exception {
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
}
