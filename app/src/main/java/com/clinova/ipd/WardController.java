package com.clinova.ipd;

import com.clinova.ipd.IpdExceptions.FacilityMismatchException;
import com.clinova.ipd.IpdExceptions.NotFoundException;
import com.clinova.ipd.WardBedService.CreateBedCommand;
import com.clinova.ipd.WardBedService.CreateWardCommand;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * IPD infrastructure endpoints (ADR-0023) — ward/bed setup. ORGADMIN only (physical infrastructure, like
 * facility registration): {@code canManageWards}.
 */
@RestController
@RequestMapping("/api/ipd")
public class WardController {

    public record CreateWardRequest(@NotNull UUID facilityId, UUID departmentId, @NotBlank String name,
                                    @NotNull WardType wardType) {
    }

    public record CreateBedRequest(@NotNull UUID wardId, @NotBlank String identifier, @NotNull UUID facilityId) {
    }

    public record IdResponse(UUID id) {
    }

    private final WardBedService service;

    public WardController(WardBedService service) {
        this.service = service;
    }

    @PreAuthorize("@access.canManageWards(#request.facilityId())")
    @PostMapping("/wards")
    public ResponseEntity<IdResponse> createWard(@RequestBody CreateWardRequest request) {
        UUID id = service.createWard(new CreateWardCommand(request.facilityId(), request.departmentId(),
                request.name(), request.wardType()));
        return ResponseEntity.status(HttpStatus.CREATED).body(new IdResponse(id));
    }

    @PreAuthorize("@access.canManageWards(#request.facilityId())")
    @PostMapping("/beds")
    public ResponseEntity<IdResponse> createBed(@RequestBody CreateBedRequest request) {
        UUID id = service.createBed(new CreateBedCommand(request.wardId(), request.identifier(), request.facilityId()));
        return ResponseEntity.status(HttpStatus.CREATED).body(new IdResponse(id));
    }

    @ExceptionHandler(NotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public Map<String, String> onNotFound(NotFoundException e) {
        return Map.of("error", "not_found");
    }

    @ExceptionHandler(FacilityMismatchException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Map<String, String> onBadRequest(FacilityMismatchException e) {
        return Map.of("error", "facility_mismatch");
    }
}
