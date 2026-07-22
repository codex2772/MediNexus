package com.clinova.encounter;

import com.clinova.shared.AuditableEvent;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * {@code encounter.EncounterCompleted} — the clinical sign-off, and the Billing trigger (ADR-0016).
 * Audited by the audit module; consumed by the billing module, which reads the details it needs
 * (including the decrypted diagnosis, in-flight) via {@code EncounterDirectory} — the event itself carries
 * NO clinical content (ADR-0021), so it isn't a plaintext shadow copy of the encrypted encounter (ADR-0020)
 * once serialized into {@code event_publication}.
 */
public record EncounterCompleted(
        UUID tenantId,
        UUID actorId,
        UUID encounterId,
        UUID patientId,
        UUID facilityId,
        Instant occurredAt,
        Map<String, Object> newState) implements AuditableEvent {

    @Override
    public String action() {
        return "ENCOUNTER_COMPLETED";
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
