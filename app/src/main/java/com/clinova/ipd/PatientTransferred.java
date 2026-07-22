package com.clinova.ipd;

import com.clinova.shared.AuditableEvent;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** {@code ipd.PatientTransferred} — an admitted patient moved from one bed to another (ADR-0023 §4). */
public record PatientTransferred(
        UUID tenantId, UUID actorId, UUID admissionId, UUID fromBedId, UUID toBedId,
        Instant occurredAt, Map<String, Object> newState) implements AuditableEvent {

    @Override
    public String action() {
        return "PATIENT_TRANSFERRED";
    }

    @Override
    public String entityType() {
        return "Admission";
    }

    @Override
    public UUID entityId() {
        return admissionId;
    }
}
