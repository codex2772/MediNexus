package com.clinova.communication;

import com.clinova.scheduling.SchedulingDirectory;
import com.clinova.scheduling.SchedulingDirectory.DueAppointment;
import com.clinova.shared.TenantContext;
import com.clinova.tenant.OrganizationDirectory;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * The reminder poll (ADR-0018 §4). No request, no JWT: it enumerates tenants from the non-RLS
 * {@code organization} table and, for each, <b>sets {@link TenantContext} before</b> any transactional
 * work, so the multi-tenancy provider binds the correct {@code app.current_tenant} at session checkout
 * (ADR-0018 §7). It needs no {@code doWork} trick — unlike an async listener, the poller opens each
 * transaction after the context is set.
 *
 * <p>{@link #remindDueForTenant} is public so tests can drive one tenant directly (including
 * concurrently, to prove idempotency) without exercising the full cross-tenant sweep.
 */
@Service
public class ReminderService {

    private static final Logger log = LoggerFactory.getLogger(ReminderService.class);

    /** Well-known actor id attributed to system-triggered work in the audit log (ADR-0018 §6/§7). */
    public static final UUID SYSTEM_ACTOR = new UUID(0L, 0L);

    private final OrganizationDirectory organizations;
    private final SchedulingDirectory scheduling;
    private final MessagingService messaging;
    private final long leadMinutes;

    public ReminderService(OrganizationDirectory organizations, SchedulingDirectory scheduling,
                           MessagingService messaging,
                           @Value("${clinova.comm.reminder.lead-minutes:1440}") long leadMinutes) {
        this.organizations = organizations;
        this.scheduling = scheduling;
        this.messaging = messaging;
        this.leadMinutes = leadMinutes;
    }

    /** One poll cycle across every tenant. Failures on one tenant don't stop the rest. */
    public void pollAllTenants() {
        Instant now = Instant.now();
        for (UUID tenantId : organizations.allTenantIds()) {
            try {
                remindDueForTenant(tenantId, now);
            } catch (RuntimeException e) {
                log.warn("Reminder poll failed for tenant {}: {}", tenantId, e.toString());
            }
        }
    }

    public int remindDueForTenant(UUID tenantId) {
        return remindDueForTenant(tenantId, Instant.now());
    }

    /** Send reminders for one tenant's appointments due within the lead-time window. Idempotent per slot. */
    public int remindDueForTenant(UUID tenantId, Instant now) {
        TenantContext.set(tenantId, SYSTEM_ACTOR);
        try {
            Instant windowEnd = now.plus(Duration.ofMinutes(leadMinutes));
            List<DueAppointment> due = scheduling.findBookedStartingBetween(now, windowEnd);
            for (DueAppointment appointment : due) {
                messaging.sendAppointmentReminder(appointment);
            }
            return due.size();
        } finally {
            TenantContext.clear();
        }
    }
}
