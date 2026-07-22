package com.clinova.consent;

import com.clinova.shared.AuditableEvent;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * {@code consent.ConsentRecorded} — a consent grant or withdrawal was persisted (ADR-0019 §6). Rides the
 * proven audit rail (ADR-0006). For this module the audit row is close to the actual DPDP compliance
 * evidence: proof of what was consented/withdrawn, for which purpose, when, and how.
 */
public record ConsentRecorded(
        UUID tenantId,
        UUID actorId,
        UUID recordId,
        ConsentSubjectType subjectType,
        UUID subjectId,
        ConsentPurpose purpose,
        ConsentStatus status,
        Instant occurredAt,
        Map<String, Object> newState) implements AuditableEvent {

    @Override
    public String action() {
        return status == ConsentStatus.GRANTED ? "CONSENT_GRANTED" : "CONSENT_WITHDRAWN";
    }

    @Override
    public String entityType() {
        return "ConsentRecord";
    }

    @Override
    public UUID entityId() {
        return recordId;
    }
}
