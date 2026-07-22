package com.clinova.patient;

import com.clinova.shared.AuditableEvent;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * {@code crm.PatientRegistered} (§11.3). Published in the SAME transaction as the patient insert
 * (Spring Modulith registry = transactional outbox, ADR-0006). The audit module consumes it after
 * commit.
 *
 * <p>Carries NO PII (ADR-0021): the patient name/phone are not in the event — they live encrypted on the
 * patient row (ADR-0020). This event is serialized into {@code event_publication}, so a plaintext field
 * here would be a shadow copy of the very data we encrypted. {@code mrn} is an internal generated code.
 */
public record PatientRegistered(
        UUID tenantId,
        UUID actorId,
        UUID patientId,
        String mrn,
        Instant occurredAt,
        Map<String, Object> newState) implements AuditableEvent {

    @Override
    public String action() {
        return "PATIENT_REGISTERED";
    }

    @Override
    public String entityType() {
        return "Patient";
    }

    @Override
    public UUID entityId() {
        return patientId;
    }
}
