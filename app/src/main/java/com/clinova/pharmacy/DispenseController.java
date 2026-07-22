package com.clinova.pharmacy;

import com.clinova.pharmacy.DispenseService.DispenseCommand;
import com.clinova.pharmacy.DispenseService.DispenseLine;
import com.clinova.pharmacy.PharmacyExceptions.FacilityMismatchException;
import com.clinova.pharmacy.PharmacyExceptions.InsufficientStockException;
import com.clinova.pharmacy.PharmacyExceptions.InvalidPharmacyRequestException;
import com.clinova.pharmacy.PharmacyExceptions.NotFoundException;
import jakarta.validation.constraints.NotNull;
import java.util.List;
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
 * Dispensing endpoint (ADR-0025 §3) — dispense medicines against an encounter's (free-text) prescription.
 * PHARMACIST/ORGADMIN via {@code canManagePharmacy} at the dispensing facility. Insufficient stock (including
 * the concurrent last-unit race) → 409; the whole dispense rolls back, never a partial dispense.
 */
@RestController
@RequestMapping("/api/pharmacy/dispenses")
public class DispenseController {

    public record DispenseLineRequest(@NotNull UUID medicineId, int quantity) {
    }

    public record DispenseRequest(@NotNull UUID encounterId, @NotNull UUID facilityId,
                                  @NotNull List<DispenseLineRequest> lines) {
    }

    public record IdResponse(UUID id) {
    }

    private final DispenseService service;

    public DispenseController(DispenseService service) {
        this.service = service;
    }

    @PreAuthorize("@access.canManagePharmacy(#request.facilityId())")
    @PostMapping
    public ResponseEntity<IdResponse> dispense(@RequestBody DispenseRequest request) {
        List<DispenseLine> lines = request.lines() == null ? List.of()
                : request.lines().stream().map(l -> new DispenseLine(l.medicineId(), l.quantity())).toList();
        UUID id = service.dispense(new DispenseCommand(request.encounterId(), request.facilityId(), lines));
        return ResponseEntity.status(HttpStatus.CREATED).body(new IdResponse(id));
    }

    @ExceptionHandler(NotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public Map<String, String> onNotFound(NotFoundException e) {
        return Map.of("error", "not_found");
    }

    @ExceptionHandler(InsufficientStockException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public Map<String, String> onConflict(InsufficientStockException e) {
        return Map.of("error", "insufficient_stock");
    }

    @ExceptionHandler({FacilityMismatchException.class, InvalidPharmacyRequestException.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Map<String, String> onBadRequest(RuntimeException e) {
        return Map.of("error", "bad_request");
    }
}
