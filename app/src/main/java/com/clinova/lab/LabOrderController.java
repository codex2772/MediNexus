package com.clinova.lab;

import com.clinova.lab.LabExceptions.FacilityMismatchException;
import com.clinova.lab.LabExceptions.InvalidLabRequestException;
import com.clinova.lab.LabExceptions.InvalidLabTransitionException;
import com.clinova.lab.LabExceptions.LabConflictException;
import com.clinova.lab.LabExceptions.NotFoundException;
import com.clinova.lab.LabOrderService.AmendCommand;
import com.clinova.lab.LabOrderService.LabResultsView;
import com.clinova.lab.LabOrderService.OrderCommand;
import com.clinova.lab.LabOrderService.ResultCommand;
import com.clinova.lab.LabOrderService.ResultEntry;
import jakarta.validation.constraints.NotNull;
import java.util.List;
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
 * Lab order + result endpoints (ADR-0026 §3). Ordering is a clinical act (DOCTOR, {@code canOrderLab});
 * collect/result/report/cancel/amend are bench work (LAB_TECHNICIAN/ORGADMIN, {@code canManageLabFulfilment});
 * viewing a decrypted result is a clinical read (DOCTOR/LAB_TECHNICIAN/ORGADMIN, {@code canViewLabResult}) and
 * is audited. Lost lifecycle races and forbidden transitions → 409; the result value never appears in a URL.
 */
@RestController
@RequestMapping("/api/lab/orders")
public class LabOrderController {

    public record OrderRequest(@NotNull UUID encounterId, @NotNull UUID facilityId, @NotNull List<UUID> testIds) {
    }

    public record FacilityRequest(@NotNull UUID facilityId) {
    }

    public record ResultEntryRequest(@NotNull UUID testId, @NotNull String resultValue, String unit,
                                     String referenceRange, LabAbnormalFlag abnormalFlag, String interpretation) {
    }

    public record ResultsRequest(@NotNull UUID facilityId, @NotNull List<ResultEntryRequest> entries) {
    }

    public record AmendRequest(@NotNull UUID facilityId, @NotNull ResultEntryRequest entry) {
    }

    public record IdResponse(UUID id) {
    }

    private final LabOrderService service;

    public LabOrderController(LabOrderService service) {
        this.service = service;
    }

    @PreAuthorize("@access.canOrderLab(#request.facilityId())")
    @PostMapping
    public ResponseEntity<IdResponse> order(@RequestBody OrderRequest request) {
        UUID id = service.order(new OrderCommand(request.encounterId(), request.facilityId(), request.testIds()));
        return ResponseEntity.status(HttpStatus.CREATED).body(new IdResponse(id));
    }

    @PreAuthorize("@access.canManageLabFulfilment(#request.facilityId())")
    @PostMapping("/{id}/collect")
    public ResponseEntity<Void> collect(@PathVariable UUID id, @RequestBody FacilityRequest request) {
        service.collectSample(id, request.facilityId());
        return ResponseEntity.noContent().build();
    }

    @PreAuthorize("@access.canManageLabFulfilment(#request.facilityId())")
    @PostMapping("/{id}/results")
    public ResponseEntity<Void> result(@PathVariable UUID id, @RequestBody ResultsRequest request) {
        service.resultOrder(new ResultCommand(id, request.facilityId(), request.entries().stream()
                .map(LabOrderController::toEntry).toList()));
        return ResponseEntity.noContent().build();
    }

    @PreAuthorize("@access.canManageLabFulfilment(#request.facilityId())")
    @PostMapping("/{id}/report")
    public ResponseEntity<Void> report(@PathVariable UUID id, @RequestBody FacilityRequest request) {
        service.report(id, request.facilityId());
        return ResponseEntity.noContent().build();
    }

    @PreAuthorize("@access.canManageLabFulfilment(#request.facilityId())")
    @PostMapping("/{id}/cancel")
    public ResponseEntity<Void> cancel(@PathVariable UUID id, @RequestBody FacilityRequest request) {
        service.cancel(id, request.facilityId());
        return ResponseEntity.noContent().build();
    }

    @PreAuthorize("@access.canManageLabFulfilment(#request.facilityId())")
    @PostMapping("/{id}/amend")
    public ResponseEntity<Void> amend(@PathVariable UUID id, @RequestBody AmendRequest request) {
        service.amendResult(new AmendCommand(id, request.facilityId(), toEntry(request.entry())));
        return ResponseEntity.noContent().build();
    }

    @PreAuthorize("@access.canViewLabResult(#facilityId)")
    @GetMapping("/{id}/results")
    public ResponseEntity<LabResultsView> viewResults(@PathVariable UUID id, @RequestParam UUID facilityId) {
        return ResponseEntity.ok(service.viewResults(id, facilityId));
    }

    private static ResultEntry toEntry(ResultEntryRequest r) {
        return new ResultEntry(r.testId(), r.resultValue(), r.unit(), r.referenceRange(),
                r.abnormalFlag(), r.interpretation());
    }

    @ExceptionHandler(NotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public Map<String, String> onNotFound(NotFoundException e) {
        return Map.of("error", "not_found");
    }

    @ExceptionHandler({InvalidLabTransitionException.class, LabConflictException.class})
    @ResponseStatus(HttpStatus.CONFLICT)
    public Map<String, String> onConflict(RuntimeException e) {
        return Map.of("error", "lab_conflict");
    }

    @ExceptionHandler({FacilityMismatchException.class, InvalidLabRequestException.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Map<String, String> onBadRequest(RuntimeException e) {
        return Map.of("error", "bad_request");
    }
}
