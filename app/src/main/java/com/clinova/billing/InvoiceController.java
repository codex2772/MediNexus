package com.clinova.billing;

import com.clinova.billing.InvoiceService.AddLineItemCommand;
import com.clinova.billing.InvoiceService.InvoiceView;
import com.clinova.billing.PaymentService.RecordPaymentCommand;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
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
 * Invoice endpoints (ADR-0016). Financial operations — RECEPTIONIST/ORGADMIN only (see AccessEvaluator);
 * deliberately NOT the clinical DOCTOR role. RBAC/ABAC follows the established split.
 */
@RestController
@RequestMapping("/api/invoices")
public class InvoiceController {

    public record AddLineItemRequest(@NotBlank String description, long amountPaise, String hsnSacCode,
                                     TaxCategory taxCategory, int gstRatePercent, @NotNull UUID facilityId) {
    }

    public record FacilityRequest(@NotNull UUID facilityId) {
    }

    public record RecordPaymentRequest(long amountPaise, @NotNull PaymentMethod method, @NotNull UUID facilityId) {
    }

    public record IdResponse(UUID id) {
    }

    private final InvoiceService invoices;
    private final PaymentService payments;

    public InvoiceController(InvoiceService invoices, PaymentService payments) {
        this.invoices = invoices;
        this.payments = payments;
    }

    @PreAuthorize("@access.canManageBilling(#facilityId)")
    @GetMapping("/{id}")
    public InvoiceView get(@PathVariable UUID id, @RequestParam UUID facilityId) {
        return invoices.getView(id, facilityId);
    }

    @PreAuthorize("@access.canManageBilling(#request.facilityId())")
    @PostMapping("/{id}/line-items")
    public ResponseEntity<IdResponse> addLineItem(@PathVariable UUID id, @RequestBody AddLineItemRequest request) {
        UUID lineId = invoices.addLineItem(new AddLineItemCommand(id, request.description(), request.amountPaise(),
                request.hsnSacCode(), request.taxCategory(), request.gstRatePercent(), request.facilityId()));
        return ResponseEntity.status(HttpStatus.CREATED).body(new IdResponse(lineId));
    }

    @PreAuthorize("@access.canManageBilling(#request.facilityId())")
    @PostMapping("/{id}/issue")
    public ResponseEntity<Void> issue(@PathVariable UUID id, @RequestBody FacilityRequest request) {
        invoices.issue(id, request.facilityId());
        return ResponseEntity.noContent().build();
    }

    @PreAuthorize("@access.canManageBilling(#request.facilityId())")
    @PostMapping("/{id}/cancel")
    public ResponseEntity<Void> cancel(@PathVariable UUID id, @RequestBody FacilityRequest request) {
        invoices.cancel(id, request.facilityId());
        return ResponseEntity.noContent().build();
    }

    @PreAuthorize("@access.canManageBilling(#request.facilityId())")
    @PostMapping("/{id}/payments")
    public ResponseEntity<IdResponse> recordPayment(@PathVariable UUID id, @RequestBody RecordPaymentRequest request) {
        UUID paymentId = payments.recordPayment(new RecordPaymentCommand(id, request.amountPaise(), request.method(), request.facilityId()));
        return ResponseEntity.status(HttpStatus.CREATED).body(new IdResponse(paymentId));
    }

    @ExceptionHandler(InvoiceNotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public Map<String, String> onNotFound(InvoiceNotFoundException e) {
        return Map.of("error", "invoice_not_found");
    }

    @ExceptionHandler(InvoiceStateException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public Map<String, String> onState(InvoiceStateException e) {
        return Map.of("error", "invoice_state_conflict");
    }

    @ExceptionHandler({InvoiceFacilityMismatchException.class, IllegalArgumentException.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Map<String, String> onBadRequest(RuntimeException e) {
        return Map.of("error", "bad_request");
    }
}
