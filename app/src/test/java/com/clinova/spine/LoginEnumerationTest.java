package com.clinova.spine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.clinova.AbstractPostgresIT;
import com.clinova.iam.UserProvisioningService;
import com.clinova.shared.TenantContext;
import com.clinova.tenant.TenantProvisioningService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Proves login is enumeration-safe (ADR-0013 Step 6): unknown tenant, unknown user, and wrong password
 * all return an IDENTICAL response (status + body). A dummy bcrypt comparison on the not-found paths
 * keeps timing comparable — checked with a lenient ratio so a short-circuit (no hashing) would be caught.
 */
@AutoConfigureMockMvc
class LoginEnumerationTest extends AbstractPostgresIT {

    private static final UUID SYSTEM_ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000000");

    @Autowired
    private TenantProvisioningService tenants;
    @Autowired
    private UserProvisioningService users;
    @Autowired
    private MockMvc mvc;

    @Test
    void unknown_tenant_unknown_user_and_wrong_password_are_indistinguishable() throws Exception {
        UUID orgId = UUID.randomUUID();
        String slug = "enum-" + orgId.toString().substring(0, 8);
        tenants.createOrganization(orgId, slug, "Enumeration Clinic");
        TenantContext.set(orgId, SYSTEM_ACTOR);
        try {
            users.createUser(UUID.randomUUID(), orgId, UUID.randomUUID(), null,
                    "real@enum.test", "Reception", "Receptionist", "correct-password", SYSTEM_ACTOR);
        } finally {
            TenantContext.clear();
        }

        // Warm up (bcrypt/JIT) so the timing comparison isn't dominated by first-call cost.
        attempt("nope.clinova.in", "x@x.test", "x");

        MvcResult unknownTenant = attempt("no-such-tenant.clinova.in", "real@enum.test", "correct-password");
        MvcResult unknownUser = attempt(slug + ".clinova.in", "ghost@enum.test", "correct-password");
        MvcResult wrongPassword = attempt(slug + ".clinova.in", "real@enum.test", "wrong-password");

        // Identical status + body across all three failure modes.
        assertThat(unknownTenant.getResponse().getStatus()).isEqualTo(401);
        assertThat(unknownUser.getResponse().getStatus()).isEqualTo(401);
        assertThat(wrongPassword.getResponse().getStatus()).isEqualTo(401);
        String body = wrongPassword.getResponse().getContentAsString();
        assertThat(unknownTenant.getResponse().getContentAsString()).isEqualTo(body);
        assertThat(unknownUser.getResponse().getContentAsString()).isEqualTo(body);
        assertThat(body).contains("invalid_credentials");

        // Lenient timing sanity: no case is dramatically faster (which would mean bcrypt was skipped).
        long tTenant = timeOf("no-such-tenant.clinova.in", "real@enum.test", "correct-password");
        long tUser = timeOf(slug + ".clinova.in", "ghost@enum.test", "correct-password");
        long tPass = timeOf(slug + ".clinova.in", "real@enum.test", "wrong-password");
        long min = Math.min(tTenant, Math.min(tUser, tPass));
        long max = Math.max(tTenant, Math.max(tUser, tPass));
        assertThat(min)
                .as("no failure path should short-circuit before the bcrypt comparison (min=%d, max=%d micros)", min, max)
                .isGreaterThanOrEqualTo(max / 5);
    }

    private MvcResult attempt(String host, String email, String password) throws Exception {
        String body = String.format("{\"email\":\"%s\",\"password\":\"%s\"}", email, password);
        return mvc.perform(post("/api/auth/login")
                        .header("Host", host)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andReturn();
    }

    private long timeOf(String host, String email, String password) throws Exception {
        long start = System.nanoTime();
        attempt(host, email, password);
        return (System.nanoTime() - start) / 1000; // micros
    }
}
