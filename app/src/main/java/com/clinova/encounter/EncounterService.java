package com.clinova.encounter;

import com.clinova.shared.TenantContext;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Encounter documentation: create a DRAFT, then COMPLETE (the immutable sign-off that triggers billing).
 * Every write is audited (Step 6). Completion emits {@link EncounterCompleted}.
 */
@Service
public class EncounterService {

    public record CreateEncounterCommand(UUID patientId, UUID providerUserId, UUID facilityId, UUID departmentId,
                                         UUID appointmentId, BigDecimal heightCm, BigDecimal weightKg,
                                         Integer bpSystolic, Integer bpDiastolic, BigDecimal temperatureC,
                                         String clinicalNotes, String diagnosisCode, String prescription) {
    }

    private final EncounterRepository encounters;
    private final ApplicationEventPublisher events;

    public EncounterService(EncounterRepository encounters, ApplicationEventPublisher events) {
        this.encounters = encounters;
        this.events = events;
    }

    @Transactional
    public UUID create(CreateEncounterCommand c) {
        UUID tenantId = requireTenant();
        UUID actor = TenantContext.getActor();
        UUID id = UUID.randomUUID();
        encounters.save(Encounter.createDraft(id, tenantId, c.patientId(), c.providerUserId(), c.facilityId(),
                c.departmentId(), c.appointmentId(), c.heightCm(), c.weightKg(), c.bpSystolic(), c.bpDiastolic(),
                c.temperatureC(), c.clinicalNotes(), c.diagnosisCode(), c.prescription()));
        events.publishEvent(new EncounterCreated(tenantId, actor, id, c.patientId(), c.providerUserId(),
                Instant.now(), Map.of("patientId", c.patientId().toString(), "status", "DRAFT")));
        return id;
    }

    @Transactional
    public void complete(UUID encounterId, UUID requestFacilityId) {
        UUID tenantId = requireTenant();
        UUID actor = TenantContext.getActor();
        Encounter encounter = encounters.findById(encounterId)
                .orElseThrow(() -> new EncounterNotFoundException(encounterId));
        if (!encounter.getFacilityId().equals(requestFacilityId)) {
            throw new EncounterFacilityMismatchException(encounterId);
        }
        encounter.complete();
        try {
            encounters.saveAndFlush(encounter);
        } catch (OptimisticLockingFailureException e) {
            throw new EncounterConflictException(encounterId, "concurrent completion");
        }
        // No clinical content in the event or its snapshot (ADR-0021): billing reads the decrypted diagnosis
        // in-flight via EncounterDirectory; the audit records only that the encounter was completed.
        events.publishEvent(new EncounterCompleted(tenantId, actor, encounter.getId(), encounter.getPatientId(),
                encounter.getFacilityId(), Instant.now(), Map.of("status", "COMPLETED")));
    }

    /**
     * View the decrypted clinical record, auditing the access (ADR-0020 §5). Runs in a read-write
     * transaction because the audit event must be persisted to the publication registry — a read that
     * records who looked. Scoped to the clinical-detail view; internal system reads (billing's
     * {@code EncounterDirectory}) are not audited as human views.
     */
    @Transactional
    public EncounterClinicalRecord viewClinicalRecord(UUID encounterId, UUID requestFacilityId) {
        UUID tenantId = requireTenant();
        UUID actor = TenantContext.getActor();
        Encounter encounter = encounters.findById(encounterId)
                .orElseThrow(() -> new EncounterNotFoundException(encounterId));
        if (!encounter.getFacilityId().equals(requestFacilityId)) {
            throw new EncounterFacilityMismatchException(encounterId);
        }

        events.publishEvent(new ClinicalRecordViewed(tenantId, actor, encounter.getId(), encounter.getPatientId(),
                Instant.now(), Map.of("patientId", encounter.getPatientId().toString(),
                        "encounterId", encounter.getId().toString())));

        return new EncounterClinicalRecord(encounter.getId(), encounter.getPatientId(),
                encounter.getProviderUserId(), encounter.getFacilityId(), encounter.getClinicalNotes(),
                encounter.getDiagnosisCode(), encounter.getPrescription(), encounter.getStatus().name());
    }

    private static UUID requireTenant() {
        UUID tenantId = TenantContext.getTenant();
        if (tenantId == null) {
            throw new IllegalStateException("No tenant bound to the current request");
        }
        return tenantId;
    }
}
