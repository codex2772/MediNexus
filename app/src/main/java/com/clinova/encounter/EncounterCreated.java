package com.clinova.encounter;

import com.clinova.shared.AuditableEvent;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** {@code encounter.EncounterCreated} — a DRAFT encounter was opened. Audited (Step 6). */
public record EncounterCreated(
        UUID tenantId,
        UUID actorId,
        UUID encounterId,
        UUID patientId,
        UUID providerUserId,
        Instant occurredAt,
        Map<String, Object> newState) implements AuditableEvent {

    @Override
    public String action() {
        return "ENCOUNTER_CREATED";
    }

    @Override
    public String entityType() {
        return "Encounter";
    }

    @Override
    public UUID entityId() {
        return encounterId;
    }
}
