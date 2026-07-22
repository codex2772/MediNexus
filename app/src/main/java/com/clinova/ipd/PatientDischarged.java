package com.clinova.ipd;

import com.clinova.shared.AuditableEvent;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** {@code ipd.PatientDischarged} — an admission reached its terminal, immutable DISCHARGED state (ADR-0023 §5). */
public record PatientDischarged(
        UUID tenantId, UUID actorId, UUID admissionId, UUID patientId, UUID bedId,
        Instant occurredAt, Map<String, Object> newState) implements AuditableEvent {

    @Override
    public String action() {
        return "PATIENT_DISCHARGED";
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
