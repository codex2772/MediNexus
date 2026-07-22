package com.clinova.encounter;

import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Encounter's public read API (exposed surface). Lets billing read what it needs to build an invoice
 * (ADR-0016) without reaching into encounter internals. Encounter has zero knowledge of billing.
 */
@Service
public class EncounterDirectory {

    private final EncounterRepository encounters;

    public EncounterDirectory(EncounterRepository encounters) {
        this.encounters = encounters;
    }

    @Transactional(readOnly = true)
    public Optional<EncounterSummary> findSummary(UUID encounterId) {
        return encounters.findById(encounterId).map(e -> new EncounterSummary(
                e.getId(), e.getPatientId(), e.getProviderUserId(), e.getFacilityId(), e.getDiagnosisCode()));
    }
}
