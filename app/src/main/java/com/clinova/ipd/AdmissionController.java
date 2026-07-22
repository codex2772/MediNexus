package com.clinova.ipd;

import com.clinova.ipd.AdmissionService.AdmitCommand;
import com.clinova.ipd.AdmissionService.DischargeCommand;
import com.clinova.ipd.AdmissionService.TransferCommand;
import com.clinova.ipd.IpdExceptions.AdmissionNotActiveException;
import com.clinova.ipd.IpdExceptions.BedUnavailableException;
import com.clinova.ipd.IpdExceptions.FacilityMismatchException;
import com.clinova.ipd.IpdExceptions.InvalidIpdRequestException;
import com.clinova.ipd.IpdExceptions.NotFoundException;
import jakarta.validation.constraints.NotNull;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * IPD occupancy endpoints (ADR-0023) — admit, transfer, discharge. NURSE/ORGADMIN ward operations:
 * {@code canManageAdmission}; the service verifies the resource's facility matches the caller's scope.
 */
@RestController
@RequestMapping("/api/ipd/admissions")
public class AdmissionController {

    public record AdmitRequest(@NotNull UUID patientId, @NotNull UUID admittingDoctorUserId, @NotNull UUID bedId,
                               @NotNull UUID facilityId, String admissionReason) {
    }

    public record TransferRequest(@NotNull UUID targetBedId, @NotNull UUID facilityId) {
    }

    public record DischargeRequest(@NotNull UUID facilityId) {
    }

    public record IdResponse(UUID id) {
    }

    private final AdmissionService service;

    public AdmissionController(AdmissionService service) {
        this.service = service;
    }

    @PreAuthorize("@access.canManageAdmission(#request.facilityId())")
    @PostMapping
    public ResponseEntity<IdResponse> admit(@RequestBody AdmitRequest request) {
        UUID id = service.admit(new AdmitCommand(request.patientId(), request.admittingDoctorUserId(),
                request.bedId(), request.facilityId(), request.admissionReason()));
        return ResponseEntity.status(HttpStatus.CREATED).body(new IdResponse(id));
    }

    @PreAuthorize("@access.canManageAdmission(#request.facilityId())")
    @PostMapping("/{id}/transfer")
    public ResponseEntity<Void> transfer(@PathVariable UUID id, @RequestBody TransferRequest request) {
        service.transfer(new TransferCommand(id, request.targetBedId(), request.facilityId()));
        return ResponseEntity.noContent().build();
    }

    @PreAuthorize("@access.canManageAdmission(#request.facilityId())")
    @PostMapping("/{id}/discharge")
    public ResponseEntity<Void> discharge(@PathVariable UUID id, @RequestBody DischargeRequest request) {
        service.discharge(new DischargeCommand(id, request.facilityId()));
        return ResponseEntity.noContent().build();
    }

    @ExceptionHandler(NotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public Map<String, String> onNotFound(NotFoundException e) {
        return Map.of("error", "not_found");
    }

    @ExceptionHandler({BedUnavailableException.class, AdmissionNotActiveException.class})
    @ResponseStatus(HttpStatus.CONFLICT)
    public Map<String, String> onConflict(RuntimeException e) {
        return Map.of("error", "ipd_conflict");
    }

    @ExceptionHandler({FacilityMismatchException.class, InvalidIpdRequestException.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Map<String, String> onBadRequest(RuntimeException e) {
        return Map.of("error", "bad_request");
    }
}
