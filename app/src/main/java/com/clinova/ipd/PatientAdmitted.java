package com.clinova.ipd;

import com.clinova.shared.AuditableEvent;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * {@code ipd.PatientAdmitted} — a patient was admitted to a bed. Carries only ids (ADR-0021): the
 * admission reason is clinical free-text and is NOT in the event (it lives encrypted on the admission row).
 */
public record PatientAdmitted(
        UUID tenantId, UUID actorId, UUID admissionId, UUID patientId, UUID bedId, UUID admittingDoctorUserId,
        Instant occurredAt, Map<String, Object> newState) implements AuditableEvent {

    @Override
    public String action() {
        return "PATIENT_ADMITTED";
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
