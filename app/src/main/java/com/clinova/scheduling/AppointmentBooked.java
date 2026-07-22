package com.clinova.scheduling;

import com.clinova.shared.AuditableEvent;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * {@code scheduling.AppointmentBooked} — published in the SAME transaction as the slot booking, through
 * the Spring Modulith event registry (ADR-0006), into the proven audit rail. Implements
 * {@link AuditableEvent} so the audit module records it without depending on this module's types.
 */
public record AppointmentBooked(
        UUID tenantId,
        UUID actorId,
        UUID slotId,
        UUID providerUserId,
        UUID patientId,
        Instant startAt,
        String bookedVia,
        Instant occurredAt,
        Map<String, Object> newState) implements AuditableEvent {

    @Override
    public String action() {
        return "APPOINTMENT_BOOKED";
    }

    @Override
    public String entityType() {
        return "Appointment";
    }

    @Override
    public UUID entityId() {
        return slotId;
    }
}
