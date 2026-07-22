package com.clinova.tenant;

import com.clinova.tenant.FacilityService.RegisterFacilityCommand;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Facility registration incl. GST details (ADR-0017). Org-level admin action → ORGADMIN. */
@RestController
@RequestMapping("/api/facilities")
public class FacilityController {

    public record RegisterFacilityRequest(@NotNull UUID facilityId, @NotBlank String name, String gstin,
                                          String legalName, String addressLine, String stateCode) {
    }

    public record IdResponse(UUID id) {
    }

    private final FacilityService facilities;

    public FacilityController(FacilityService facilities) {
        this.facilities = facilities;
    }

    @PreAuthorize("hasRole('ORGADMIN')")
    @PostMapping
    public ResponseEntity<IdResponse> register(@RequestBody RegisterFacilityRequest request) {
        UUID id = facilities.registerFacility(new RegisterFacilityCommand(request.facilityId(), request.name(),
                request.gstin(), request.legalName(), request.addressLine(), request.stateCode()));
        return ResponseEntity.status(HttpStatus.CREATED).body(new IdResponse(id));
    }
}
