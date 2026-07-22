package com.clinova.encounter;

import java.util.UUID;

/** Public read view of an encounter — what other modules (e.g. billing) may know. ADR-0016. */
public record EncounterSummary(
        UUID encounterId,
        UUID patientId,
        UUID providerUserId,
        UUID facilityId,
        String diagnosisCode) {
}
