package com.clinova.scheduling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.clinova.AbstractPostgresIT;
import com.clinova.iam.UserProvisioningService;
import com.clinova.patient.PatientRegistrationService;
import com.clinova.patient.PatientRegistrationService.RegisterPatientCommand;
import com.clinova.scheduling.AvailabilityService.OpenSlotCommand;
import com.clinova.scheduling.ProviderService.RegisterProviderCommand;
import com.clinova.shared.TenantContext;
import com.clinova.tenant.TenantProvisioningService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

/**
 * Proves booking concurrency safety (Step 5, ADR-0014) — the same "prove it broke or prove it didn't"
 * rigor as the pool-safety tests. A real thread pool fires genuinely concurrent HTTP booking attempts at
 * ONE open slot; exactly one must get 201 and the rest a clean 409, with no double-booked state.
 *
 * <p>Runs on a real port ({@code RANDOM_PORT}) with real Tomcat + security + DB. Uses the guarded
 * local/test dev tenant-slug header (java.net.http restricts the Host header), which the profile below
 * enables — the same routed-tenant path, just via header instead of subdomain.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestPropertySource(properties = "clinova.security.tenant-resolution.dev-header-fallback=true")
class SlotBookingConcurrencyTest extends AbstractPostgresIT {

    private static final UUID SYSTEM_ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000000");
    private static final int CONCURRENCY = 16;

    @LocalServerPort
    private int port;
    @Autowired
    private TenantProvisioningService tenants;
    @Autowired
    private UserProvisioningService users;
    @Autowired
    private PatientRegistrationService patients;
    @Autowired
    private ProviderService providers;
    @Autowired
    private AvailabilityService availability;
    @Autowired
    private DataSource dataSource;
    @Autowired
    private ObjectMapper json;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void concurrent_bookings_of_one_slot_yield_exactly_one_success() throws Exception {
        // --- provision: tenant (with slug), booker, provider doctor, patient, one OPEN slot ---
        UUID tenantId = UUID.randomUUID();
        String slug = "conc" + tenantId.toString().substring(0, 8);
        UUID facilityId = UUID.randomUUID();
        UUID doctorId = UUID.randomUUID();
        tenants.createOrganization(tenantId, slug, "Concurrency Clinic");

        UUID patientId;
        UUID slotId;
        TenantContext.set(tenantId, SYSTEM_ACTOR);
        try {
            users.createUser(UUID.randomUUID(), tenantId, facilityId, null,
                    "booker@conc.test", "Booker", "Receptionist", "pw-conc", SYSTEM_ACTOR);
            users.createUser(doctorId, tenantId, facilityId, null,
                    "doc@conc.test", "Doc", "Doctor", "pw-conc", SYSTEM_ACTOR);
            providers.registerProvider(new RegisterProviderCommand(doctorId, "Dermatology", 15));
            patientId = patients.register(new RegisterPatientCommand(
                    "Concurrent Patient", "+910000000000", "female", null, facilityId)).getId();
            slotId = availability.openSlot(new OpenSlotCommand(doctorId, facilityId, null,
                    Instant.parse("2026-09-01T09:00:00Z"), Instant.parse("2026-09-01T09:15:00Z")));
        } finally {
            TenantContext.clear();
        }

        String token = login(slug, "booker@conc.test", "pw-conc");
        String bookingBody = String.format(
                "{\"slotId\":\"%s\",\"patientId\":\"%s\",\"facilityId\":\"%s\"}", slotId, patientId, facilityId);

        // --- fire genuinely concurrent booking attempts, released simultaneously ---
        ExecutorService pool = Executors.newFixedThreadPool(CONCURRENCY);
        CountDownLatch ready = new CountDownLatch(CONCURRENCY);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();
        for (int i = 0; i < CONCURRENCY; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                go.await();
                return bookStatus(slug, token, bookingBody);
            }));
        }
        ready.await();
        go.countDown(); // release all at once

        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> f : futures) {
            statuses.add(f.get());
        }
        pool.shutdown();

        long created = statuses.stream().filter(s -> s == 201).count();
        long conflict = statuses.stream().filter(s -> s == 409).count();
        assertThat(created).as("exactly one booking succeeds").isEqualTo(1);
        assertThat(conflict).as("every other concurrent booking gets a clean 409").isEqualTo(CONCURRENCY - 1);
        assertThat(created + conflict).as("no other status codes leaked").isEqualTo(CONCURRENCY);

        // --- the slot is booked exactly once (version incremented exactly once) ---
        assertSlotBookedExactlyOnce(tenantId, slotId, patientId);

        // --- the booking rode the event/audit rail ---
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(countAudit(tenantId, slotId)).isEqualTo(1));
    }

    // ------------------------------------------------------------------ HTTP helpers (dev-slug header)

    private String login(String slug, String email, String password) throws Exception {
        HttpResponse<String> resp = http.send(HttpRequest.newBuilder(uri("/api/auth/login"))
                .header("Content-Type", "application/json")
                .header("X-Clinova-Dev-Tenant-Slug", slug)
                .POST(HttpRequest.BodyPublishers.ofString(
                        String.format("{\"email\":\"%s\",\"password\":\"%s\"}", email, password)))
                .build(), HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).isEqualTo(200);
        return json.readTree(resp.body()).get("accessToken").asText();
    }

    private int bookStatus(String slug, String token, String body) throws Exception {
        return http.send(HttpRequest.newBuilder(uri("/api/appointments"))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + token)
                .header("X-Clinova-Dev-Tenant-Slug", slug)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build(), HttpResponse.BodyHandlers.ofString()).statusCode();
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    // ------------------------------------------------------------------ DB assertions (tenant-scoped)

    private void assertSlotBookedExactlyOnce(UUID tenant, UUID slotId, UUID expectedPatient) throws Exception {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            setTenant(c, tenant);
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT state, patient_id, version FROM appointment_slot WHERE id = ?")) {
                ps.setObject(1, slotId);
                try (ResultSet rs = ps.executeQuery()) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getString("state")).isEqualTo("BOOKED");
                    assertThat(rs.getObject("patient_id", UUID.class)).isEqualTo(expectedPatient);
                    assertThat(rs.getLong("version")).as("exactly one successful versioned update").isEqualTo(1L);
                }
            }
            c.rollback();
        }
    }

    private long countAudit(UUID tenant, UUID slotId) throws Exception {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            setTenant(c, tenant);
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT count(*) FROM audit_log WHERE entity_id = ? AND action = 'APPOINTMENT_BOOKED'")) {
                ps.setObject(1, slotId);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    long n = rs.getLong(1);
                    c.rollback();
                    return n;
                }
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
