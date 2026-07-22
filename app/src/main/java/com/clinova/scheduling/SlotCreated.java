package com.clinova.scheduling;

import com.clinova.shared.AuditableEvent;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** {@code scheduling.SlotCreated} — availability write now audited (closing the Step 1 gap). */
public record SlotCreated(
        UUID tenantId,
        UUID actorId,
        UUID slotId,
        UUID providerUserId,
        UUID facilityId,
        Instant startAt,
        Instant occurredAt,
        Map<String, Object> newState) implements AuditableEvent {

    @Override
    public String action() {
        return "SLOT_CREATED";
    }

    @Override
    public String entityType() {
        return "AppointmentSlot";
    }

    @Override
    public UUID entityId() {
        return slotId;
    }
}
