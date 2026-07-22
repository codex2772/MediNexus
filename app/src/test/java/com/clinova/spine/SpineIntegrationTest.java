package com.clinova.spine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
import java.sql.SQLException;
import java.time.Duration;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * The vertical slice + RLS + audit through the REAL auth path, with tenant resolved from the HOST
 * subdomain (ADR-0013) — no {@code tenantId} in any request body. Also proves the Step 5 cross-check
 * (token from tenant A's subdomain rejected on tenant B's host). RLS isolation is still proven with
 * raw SQL through the least-privilege datasource.
 */
@AutoConfigureMockMvc
class SpineIntegrationTest extends AbstractPostgresIT {

    private static final UUID SYSTEM_ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000000");

    @Autowired
    private TenantProvisioningService tenants;
    @Autowired
    private UserProvisioningService users;
    @Autowired
    private DataSource dataSource; // primary = clinova_app (subject to RLS)
    @Autowired
    private MockMvc mvc;
    @Autowired
    private ObjectMapper json;

    private record TenantFixture(UUID orgId, UUID userId, UUID facilityId, String slug, String email, String password) {
    }

    @Test
    void host_resolved_auth_enforces_rls_rbac_abac_crosscheck_and_delivers_audit() throws Exception {
        TenantFixture a = provisionTenant("Tenant A Clinic", "reception@a.test");
        TenantFixture b = provisionTenant("Tenant B Clinic", "reception@b.test");

        // --- 401: no / invalid token, rejected before any tenant context is bound ---
        register(a.slug(), null, a.facilityId(), "NoAuth").andExpect(status().isUnauthorized());
        register(a.slug(), "not-a-real-jwt", a.facilityId(), "BadToken").andExpect(status().isUnauthorized());

        String tokenA = login(a);

        // --- 403 (ABAC): A's receptionist may not register into B's facility (facility not in claims) ---
        register(a.slug(), tokenA, b.facilityId(), "WrongFacility").andExpect(status().isForbidden());

        // --- 403 (Step 5 cross-check): A's token replayed on B's subdomain ---
        register(b.slug(), tokenA, a.facilityId(), "ReplayedToken").andExpect(status().isForbidden());

        // --- 201: register into own facility, on own subdomain, with a real JWT ---
        String created = register(a.slug(), tokenA, a.facilityId(), "Asha Rao")
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        UUID patientA = UUID.fromString(json.readTree(created).get("id").asText());

        // === RLS isolation, proven at the DB layer (raw SQL, no tenant predicate) ===
        assertThat(countPatientById(b.orgId(), patientA)).as("tenant B cannot see A's patient").isZero();
        assertThat(countPatientById(a.orgId(), patientA)).as("tenant A sees its own").isEqualTo(1);
        assertThat(updatePatientNameById(b.orgId(), patientA, "tampered")).as("B cannot update A's row").isZero();
        assertThatThrownBy(() -> insertPatientRow(b.orgId(), a.orgId()))
                .as("B cannot insert a row owned by A").isInstanceOf(SQLException.class);

        // === audit delivered across the module boundary (patient -> audit), async ===
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(countAudit(a.orgId(), patientA, "PATIENT_REGISTERED")).isEqualTo(1));
    }

    // ------------------------------------------------------------------ provisioning + auth path

    private TenantFixture provisionTenant(String name, String email) {
        UUID orgId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID facilityId = UUID.randomUUID();
        String slug = "t" + orgId.toString().substring(0, 8);
        String password = "pw-" + email;
        tenants.createOrganization(orgId, slug, name);
        TenantContext.set(orgId, SYSTEM_ACTOR);
        try {
            users.createUser(userId, orgId, facilityId, null, email, "Reception", "Receptionist", password, SYSTEM_ACTOR);
        } finally {
            TenantContext.clear();
        }
        return new TenantFixture(orgId, userId, facilityId, slug, email, password);
    }

    private String login(TenantFixture t) throws Exception {
        String body = String.format("{\"email\":\"%s\",\"password\":\"%s\"}", t.email(), t.password());
        String resp = mvc.perform(post("/api/auth/login")
                        .header("Host", t.slug() + ".clinova.in")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(resp).get("accessToken").asText();
    }

    private org.springframework.test.web.servlet.ResultActions register(
            String hostSlug, String bearer, UUID facilityId, String name) throws Exception {
        MockHttpServletRequestBuilder req = post("/api/patients")
                .header("Host", hostSlug + ".clinova.in")
                .contentType(MediaType.APPLICATION_JSON)
                .content(patientBody(facilityId, name));
        if (bearer != null) {
            req = req.header("Authorization", "Bearer " + bearer);
        }
        return mvc.perform(req);
    }

    private String patientBody(UUID facilityId, String name) {
        return String.format(
                "{\"fullName\":\"%s\",\"phone\":\"+919812345678\",\"gender\":\"female\","
                        + "\"dateOfBirth\":\"1990-04-12\",\"facilityId\":\"%s\"}",
                name, facilityId);
    }

    // ------------------------------------------------------------------ raw-SQL RLS probes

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

    private long countPatientById(UUID scope, UUID patientId) {
        try {
            return asTenant(scope, c -> {
                try (PreparedStatement ps = c.prepareStatement("SELECT count(*) FROM patient WHERE id = ?")) {
                    ps.setObject(1, patientId);
                    try (ResultSet rs = ps.executeQuery()) {
                        rs.next();
                        return rs.getLong(1);
                    }
                }
            });
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
    }

    private int updatePatientNameById(UUID scope, UUID patientId, String newName) {
        try {
            return asTenant(scope, c -> {
                try (PreparedStatement ps = c.prepareStatement("UPDATE patient SET full_name = ? WHERE id = ?")) {
                    ps.setString(1, newName);
                    ps.setObject(2, patientId);
                    return ps.executeUpdate();
                }
            });
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
    }

    private void insertPatientRow(UUID scope, UUID rowTenant) throws SQLException {
        asTenant(scope, c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO patient (id, tenant_id, mrn, full_name, created_via, status) "
                            + "VALUES (?, ?, ?, ?, 'online', 'active')")) {
                ps.setObject(1, UUID.randomUUID());
                ps.setObject(2, rowTenant);
                ps.setString(3, "MRN-CROSS");
                ps.setString(4, "Cross Tenant");
                return ps.executeUpdate();
            }
        });
    }

    private long countAudit(UUID scope, UUID entityId, String action) {
        try {
            return asTenant(scope, c -> {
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
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
    }
}
