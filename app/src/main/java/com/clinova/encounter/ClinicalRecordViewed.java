package com.clinova.encounter;

import com.clinova.shared.AuditableEvent;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * {@code encounter.ClinicalRecordViewed} — a human viewed a patient's clinical record (ADR-0020 §5). Rides
 * the audit rail (ADR-0006) to answer "who looked at this record, and when." Deliberately carries only ids
 * in {@code newState}, never the clinical content itself — the read-audit records the access, not the data.
 */
public record ClinicalRecordViewed(
        UUID tenantId,
        UUID actorId,
        UUID encounterId,
        UUID patientId,
        Instant occurredAt,
        Map<String, Object> newState) implements AuditableEvent {

    @Override
    public String action() {
        return "CLINICAL_RECORD_VIEWED";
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
