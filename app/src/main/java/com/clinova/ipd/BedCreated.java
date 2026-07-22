package com.clinova.ipd;

import com.clinova.shared.AuditableEvent;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** {@code ipd.BedCreated} — a bed was added to a ward. Rides the proven audit rail (ADR-0006). */
public record BedCreated(
        UUID tenantId, UUID actorId, UUID bedId, UUID wardId, UUID facilityId,
        Instant occurredAt, Map<String, Object> newState) implements AuditableEvent {

    @Override
    public String action() {
        return "BED_CREATED";
    }

    @Override
    public String entityType() {
        return "Bed";
    }

    @Override
    public UUID entityId() {
        return bedId;
    }
}
