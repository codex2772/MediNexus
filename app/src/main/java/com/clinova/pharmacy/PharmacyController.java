package com.clinova.pharmacy;

import com.clinova.pharmacy.PharmacyExceptions.InvalidPharmacyRequestException;
import com.clinova.pharmacy.PharmacyExceptions.NotFoundException;
import com.clinova.pharmacy.PharmacyService.AddMedicineCommand;
import com.clinova.pharmacy.PharmacyService.ReceiveStockCommand;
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
 * Pharmacy catalog + stock-in endpoints (ADR-0025). PHARMACIST/ORGADMIN via {@code canManagePharmacy}.
 * Catalog is tenant-level (no facility in scope → org-level check); stock-in is facility-scoped.
 */
@RestController
@RequestMapping("/api/pharmacy")
public class PharmacyController {

    public record AddMedicineRequest(@NotNull String name, String form, String strength, String hsnSacCode,
                                     int gstRatePercent, boolean taxable, long unitPricePaise) {
    }

    public record ReceiveStockRequest(@NotNull UUID medicineId, @NotNull UUID facilityId, int quantity) {
    }

    public record IdResponse(UUID id) {
    }

    private final PharmacyService service;

    public PharmacyController(PharmacyService service) {
        this.service = service;
    }

    // Catalog is tenant-level (a shared product list) — no facility to scope against; org-level check.
    @PreAuthorize("@access.canManagePharmacy(null)")
    @PostMapping("/medicines")
    public ResponseEntity<IdResponse> addMedicine(@RequestBody AddMedicineRequest request) {
        UUID id = service.addMedicine(new AddMedicineCommand(request.name(), request.form(), request.strength(),
                request.hsnSacCode(), request.gstRatePercent(), request.taxable(), request.unitPricePaise()));
        return ResponseEntity.status(HttpStatus.CREATED).body(new IdResponse(id));
    }

    @PreAuthorize("@access.canManagePharmacy(#request.facilityId())")
    @PostMapping("/stock-receipts")
    public ResponseEntity<IdResponse> receiveStock(@RequestBody ReceiveStockRequest request) {
        UUID id = service.receiveStock(new ReceiveStockCommand(request.medicineId(), request.facilityId(),
                request.quantity()));
        return ResponseEntity.status(HttpStatus.CREATED).body(new IdResponse(id));
    }

    @ExceptionHandler(NotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public Map<String, String> onNotFound(NotFoundException e) {
        return Map.of("error", "not_found");
    }

    @ExceptionHandler(InvalidPharmacyRequestException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Map<String, String> onBadRequest(InvalidPharmacyRequestException e) {
        return Map.of("error", "bad_request");
    }
}
