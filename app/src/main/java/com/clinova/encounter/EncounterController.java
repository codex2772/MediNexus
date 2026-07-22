package com.clinova.encounter;

import com.clinova.encounter.EncounterService.CreateEncounterCommand;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Encounter endpoints (ADR-0016). Clinical write — restricted to DOCTOR (see AccessEvaluator). Encounter
 * creation is the only entry point (booked visit or walk-in, distinguished by nullable appointmentId).
 * There is deliberately NO update endpoint: a COMPLETED encounter is immutable.
 */
@RestController
@RequestMapping("/api/encounters")
public class EncounterController {

    public record CreateEncounterRequest(@NotNull UUID patientId, @NotNull UUID providerUserId,
                                         @NotNull UUID facilityId, UUID departmentId, UUID appointmentId,
                                         BigDecimal heightCm, BigDecimal weightKg, Integer bpSystolic,
                                         Integer bpDiastolic, BigDecimal temperatureC, String clinicalNotes,
                                         String diagnosisCode, String prescription) {
    }

    public record CompleteEncounterRequest(@NotNull UUID facilityId) {
    }

    public record IdResponse(UUID id) {
    }

    private final EncounterService encounters;

    public EncounterController(EncounterService encounters) {
        this.encounters = encounters;
    }

    @PreAuthorize("@access.canWriteEncounter(#request.facilityId())")
    @PostMapping
    public ResponseEntity<IdResponse> create(@RequestBody CreateEncounterRequest request) {
        UUID id = encounters.create(new CreateEncounterCommand(request.patientId(), request.providerUserId(),
                request.facilityId(), request.departmentId(), request.appointmentId(), request.heightCm(),
                request.weightKg(), request.bpSystolic(), request.bpDiastolic(), request.temperatureC(),
                request.clinicalNotes(), request.diagnosisCode(), request.prescription()));
        return ResponseEntity.status(HttpStatus.CREATED).body(new IdResponse(id));
    }

    @PreAuthorize("@access.canWriteEncounter(#request.facilityId())")
    @PostMapping("/{id}/complete")
    public ResponseEntity<Void> complete(@PathVariable UUID id, @RequestBody CompleteEncounterRequest request) {
        encounters.complete(id, request.facilityId());
        return ResponseEntity.noContent().build();
    }

    // Clinical-record view — returns decrypted clinical detail and emits a CLINICAL_RECORD_VIEWED audit
    // event (ADR-0020 §5). DOCTOR only. facilityId is a query param so the ABAC check has the scope.
    @PreAuthorize("@access.canViewClinicalRecord(#facilityId)")
    @GetMapping("/{id}")
    public ResponseEntity<EncounterClinicalRecord> view(@PathVariable UUID id, @RequestParam UUID facilityId) {
        return ResponseEntity.ok(encounters.viewClinicalRecord(id, facilityId));
    }

    @ExceptionHandler(EncounterNotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public Map<String, String> onNotFound(EncounterNotFoundException e) {
        return Map.of("error", "encounter_not_found");
    }

    @ExceptionHandler(EncounterConflictException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public Map<String, String> onConflict(EncounterConflictException e) {
        return Map.of("error", "encounter_conflict");
    }

    @ExceptionHandler(EncounterFacilityMismatchException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Map<String, String> onFacilityMismatch(EncounterFacilityMismatchException e) {
        return Map.of("error", "facility_mismatch");
    }
}
