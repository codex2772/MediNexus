package com.clinova.encounter;

import java.util.UUID;

/**
 * The decrypted clinical detail returned by the audited clinical-record view (ADR-0020 §5). Building this
 * is what triggers a {@link ClinicalRecordViewed} audit event.
 */
public record EncounterClinicalRecord(
        UUID encounterId,
        UUID patientId,
        UUID providerUserId,
        UUID facilityId,
        String clinicalNotes,
        String diagnosisCode,
        String prescription,
        String status) {
}
