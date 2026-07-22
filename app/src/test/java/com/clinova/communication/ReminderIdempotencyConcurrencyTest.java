package com.clinova.communication;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.clinova.AbstractPostgresIT;
import com.clinova.consent.CapturedVia;
import com.clinova.consent.ConsentPurpose;
import com.clinova.consent.ConsentService;
import com.clinova.consent.ConsentService.WithdrawConsentCommand;
import com.clinova.consent.ConsentSubjectType;
import com.clinova.patient.PatientRegistrationService;
import com.clinova.patient.PatientRegistrationService.RegisterPatientCommand;
import com.clinova.scheduling.AppointmentBookingService;
import com.clinova.scheduling.AppointmentBookingService.BookAppointmentCommand;
import com.clinova.scheduling.AvailabilityService;
import com.clinova.scheduling.AvailabilityService.OpenSlotCommand;
import com.clinova.scheduling.BookedVia;
import com.clinova.shared.TenantContext;
import com.clinova.tenant.TenantProvisioningService;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.TestPropertySource;

/**
 * Proves the reminder is sent <b>exactly once per appointment</b> even under overlapping concurrent
 * polls (ADR-0018 §6) — the test that validates the unique-constraint idempotency decision. A counting
 * provider makes "exactly one provider call" an assertion, not a hope. Send window is opened all-day so
 * the poll always sends (the window logic is proven separately in {@link SendWindowGuardTest}).
 */
@TestPropertySource(properties = {
        "clinova.comm.send-window.start-hour=0",
        "clinova.comm.send-window.end-hour=24"
})
class ReminderIdempotencyConcurrencyTest extends AbstractPostgresIT {

    private static final UUID SYSTEM_ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000000");
    private static final int POLLERS = 8;

    /** Counting stub — supersedes the logging default via {@code @Primary} so the count is authoritative. */
    static class CountingMessageProvider implements MessageProvider {
        final AtomicInteger calls = new AtomicInteger();

        @Override
        public SendOutcome send(OutboundMessage message) {
            calls.incrementAndGet();
            return SendOutcome.accepted("count-" + UUID.randomUUID());
        }
    }

    @TestConfiguration
    static class Beans {
        @Bean
        @Primary
        CountingMessageProvider countingMessageProvider() {
            return new CountingMessageProvider();
        }
    }

    @Autowired
    private TenantProvisioningService tenants;
    @Autowired
    private PatientRegistrationService patients;
    @Autowired
    private ConsentService consents;
    @Autowired
    private AvailabilityService availability;
    @Autowired
    private AppointmentBookingService booking;
    @Autowired
    private ReminderService reminders;
    @Autowired
    private CountingMessageProvider provider;
    @Autowired
    private DataSource dataSource;

    @BeforeEach
    void resetCounter() {
        provider.calls.set(0);
    }

    @Test
    void overlapping_polls_send_exactly_one_reminder_and_call_the_provider_once() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID facilityId = UUID.randomUUID();
        tenants.createOrganization(tenantId, null, "Reminder Clinic");

        Instant now = Instant.now();
        UUID appointmentId = bookAppointment(tenantId, facilityId, now.plusSeconds(3600), "+919800000020", false);

        // Fire many pollers at the same instant against the same due appointment.
        ExecutorService pool = Executors.newFixedThreadPool(POLLERS);
        CountDownLatch ready = new CountDownLatch(POLLERS);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < POLLERS; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                go.await();
                reminders.remindDueForTenant(tenantId, now);
                return null;
            }));
        }
        ready.await();
        go.countDown();
        for (Future<?> f : futures) {
            f.get();
        }
        pool.shutdown();

        assertThat(reminderCount(tenantId, appointmentId)).as("exactly one reminder row").isEqualTo(1);
        assertThat(provider.calls.get()).as("provider called exactly once").isEqualTo(1);
        assertThat(reminderStatus(tenantId, appointmentId)).as("the one reminder was SENT").isEqualTo("SENT");

        UUID messageId = reminderMessageId(tenantId, appointmentId);
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(auditCount(tenantId, messageId, "MESSAGE_SENT")).as("reminder audited").isEqualTo(1));

        // Idempotent across cycles too: a later poll must not create a second reminder or send again.
        reminders.remindDueForTenant(tenantId, now);
        assertThat(reminderCount(tenantId, appointmentId)).as("still one reminder after a second poll").isEqualTo(1);
        assertThat(provider.calls.get()).as("no second provider call").isEqualTo(1);
    }

    @Test
    void an_opted_out_patient_is_not_reminded() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID facilityId = UUID.randomUUID();
        tenants.createOrganization(tenantId, null, "Opt-out Reminder Clinic");

        Instant now = Instant.now();
        UUID appointmentId = bookAppointment(tenantId, facilityId, now.plusSeconds(3600), "+919800000021", true);

        reminders.remindDueForTenant(tenantId, now);

        assertThat(reminderCount(tenantId, appointmentId)).as("opted-out → no reminder").isZero();
        assertThat(provider.calls.get()).as("provider never called").isZero();
    }

    /** Register a patient (optionally opted-out), open a slot at {@code startAt}, and book it. */
    private UUID bookAppointment(UUID tenantId, UUID facilityId, Instant startAt, String phone, boolean optOut) {
        TenantContext.set(tenantId, SYSTEM_ACTOR);
        try {
            UUID patientId = patients.register(new RegisterPatientCommand(
                    "Sita Verma", phone, "female", LocalDate.of(1992, 3, 4), facilityId)).getId();
            if (optOut) {
                // Real consent state: withdraw TREATMENT consent (what a reminder checks), not a boolean.
                consents.withdraw(new WithdrawConsentCommand(ConsentSubjectType.PATIENT, patientId,
                        ConsentPurpose.TREATMENT_COMMUNICATION, CapturedVia.RECEPTION_VERBAL, null, facilityId));
            }
            UUID slotId = availability.openSlot(new OpenSlotCommand(
                    UUID.randomUUID(), facilityId, null, startAt, startAt.plusSeconds(1200)));
            booking.book(new BookAppointmentCommand(slotId, patientId, facilityId, BookedVia.STAFF_ON_BEHALF));
            return slotId;
        } finally {
            TenantContext.clear();
        }
    }

    private long reminderCount(UUID tenant, UUID appointmentId) throws Exception {
        return scalar(tenant, "SELECT count(*) FROM message_request WHERE appointment_id = ?", appointmentId);
    }

    private String reminderStatus(UUID tenant, UUID appointmentId) throws Exception {
        return string(tenant, "SELECT status FROM message_request WHERE appointment_id = ?", appointmentId);
    }

    private UUID reminderMessageId(UUID tenant, UUID appointmentId) throws Exception {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            setTenant(c, tenant);
            try (PreparedStatement ps = c.prepareStatement("SELECT id FROM message_request WHERE appointment_id = ?")) {
                ps.setObject(1, appointmentId);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    UUID id = rs.getObject(1, UUID.class);
                    c.rollback();
                    return id;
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

    private long scalar(UUID tenant, String sql, UUID param) throws Exception {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            setTenant(c, tenant);
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                ps.setObject(1, param);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    long n = rs.getLong(1);
                    c.rollback();
                    return n;
                }
            }
        }
    }

    private String string(UUID tenant, String sql, UUID param) throws Exception {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            setTenant(c, tenant);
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

    private void setTenant(Connection c, UUID tenant) throws Exception {
        try (PreparedStatement ps = c.prepareStatement("SELECT set_config('app.current_tenant', ?, true)")) {
            ps.setString(1, tenant.toString());
            ps.execute();
        }
    }
}
