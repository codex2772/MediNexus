package com.clinova.lab;

import com.clinova.lab.LabCatalogService.AddTestCommand;
import com.clinova.lab.LabExceptions.InvalidLabRequestException;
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
 * Lab catalog endpoint (ADR-0026 §2). Tenant-level orderable-test catalog — LAB_TECHNICIAN/ORGADMIN via
 * {@code canManageLabFulfilment} (org-level check, no facility in scope).
 */
@RestController
@RequestMapping("/api/lab")
public class LabCatalogController {

    public record AddTestRequest(@NotNull String name, String specimenType, String hsnSacCode,
                                 int gstRatePercent, boolean taxable, long unitPricePaise) {
    }

    public record IdResponse(UUID id) {
    }

    private final LabCatalogService service;

    public LabCatalogController(LabCatalogService service) {
        this.service = service;
    }

    @PreAuthorize("@access.canManageLabFulfilment(null)")
    @PostMapping("/tests")
    public ResponseEntity<IdResponse> addTest(@RequestBody AddTestRequest request) {
        UUID id = service.addTest(new AddTestCommand(request.name(), request.specimenType(), request.hsnSacCode(),
                request.gstRatePercent(), request.taxable(), request.unitPricePaise()));
        return ResponseEntity.status(HttpStatus.CREATED).body(new IdResponse(id));
    }

    @ExceptionHandler(InvalidLabRequestException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Map<String, String> onBadRequest(InvalidLabRequestException e) {
        return Map.of("error", "bad_request");
    }
}
