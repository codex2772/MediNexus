package com.clinova.ipd;

import com.clinova.shared.AuditableEvent;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** {@code ipd.WardCreated} — a ward was set up. Rides the proven audit rail (ADR-0006). */
public record WardCreated(
        UUID tenantId, UUID actorId, UUID wardId, UUID facilityId, String wardType,
        Instant occurredAt, Map<String, Object> newState) implements AuditableEvent {

    @Override
    public String action() {
        return "WARD_CREATED";
    }

    @Override
    public String entityType() {
        return "Ward";
    }

    @Override
    public UUID entityId() {
        return wardId;
    }
}
