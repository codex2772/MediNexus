package com.clinova.lead;

import com.clinova.lead.LeadConversionService.ConvertLeadCommand;
import com.clinova.lead.LeadService.CaptureLeadCommand;
import com.clinova.lead.LeadService.ChangeStatusCommand;
import com.clinova.lead.LeadService.LogContactCommand;
import jakarta.validation.constraints.NotBlank;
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
 * Lead/Growth funnel endpoints (ADR-0015). RBAC/ABAC follows the Scheduling pattern exactly:
 * {@code @PreAuthorize} checks the caller's role + the request's facility scope; the service then
 * verifies the lead's own facility matches (for existing-lead operations).
 */
@RestController
@RequestMapping("/api/leads")
public class LeadController {

    public record CaptureLeadRequest(@NotNull LeadSource source, @NotBlank String contactName,
                                     String contactPhone, String contactEmail, @NotNull UUID facilityId,
                                     UUID departmentId, UUID assignedStaffUserId) {
    }

    public record ChangeStatusRequest(@NotNull LeadStatus status, String reason, @NotNull UUID facilityId) {
    }

    public record LogContactRequest(@NotNull ContactChannel channel, String note, @NotNull UUID facilityId) {
    }

    public record ConvertRequest(@NotNull UUID facilityId) {
    }

    public record IdResponse(UUID id) {
    }

    public record ConvertResponse(UUID leadId, UUID patientId) {
    }

    private final LeadService leadService;
    private final LeadConversionService conversionService;

    public LeadController(LeadService leadService, LeadConversionService conversionService) {
        this.leadService = leadService;
        this.conversionService = conversionService;
    }

    @PreAuthorize("@access.canManageLead(#request.facilityId())")
    @PostMapping
    public ResponseEntity<IdResponse> capture(@RequestBody CaptureLeadRequest request) {
        UUID id = leadService.capture(new CaptureLeadCommand(request.source(), request.contactName(),
                request.contactPhone(), request.contactEmail(), request.facilityId(),
                request.departmentId(), request.assignedStaffUserId()));
        return ResponseEntity.status(HttpStatus.CREATED).body(new IdResponse(id));
    }

    @PreAuthorize("@access.canManageLead(#request.facilityId())")
    @PostMapping("/{id}/status")
    public ResponseEntity<Void> changeStatus(@PathVariable UUID id, @RequestBody ChangeStatusRequest request) {
        leadService.changeStatus(new ChangeStatusCommand(id, request.status(), request.reason(), request.facilityId()));
        return ResponseEntity.noContent().build();
    }

    @PreAuthorize("@access.canManageLead(#request.facilityId())")
    @PostMapping("/{id}/contact-log")
    public ResponseEntity<IdResponse> logContact(@PathVariable UUID id, @RequestBody LogContactRequest request) {
        UUID logId = leadService.logContact(new LogContactCommand(id, request.channel(), request.note(), request.facilityId()));
        return ResponseEntity.status(HttpStatus.CREATED).body(new IdResponse(logId));
    }

    @PreAuthorize("@access.canManageLead(#request.facilityId())")
    @PostMapping("/{id}/convert")
    public ResponseEntity<ConvertResponse> convert(@PathVariable UUID id, @RequestBody ConvertRequest request) {
        UUID patientId = conversionService.convert(new ConvertLeadCommand(id, request.facilityId()));
        return ResponseEntity.status(HttpStatus.CREATED).body(new ConvertResponse(id, patientId));
    }

    @ExceptionHandler(LeadNotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public Map<String, String> onNotFound(LeadNotFoundException e) {
        return Map.of("error", "lead_not_found");
    }

    @ExceptionHandler(LeadConflictException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public Map<String, String> onConflict(LeadConflictException e) {
        return Map.of("error", "lead_conflict");
    }

    @ExceptionHandler({LeadFacilityMismatchException.class, IllegalArgumentException.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Map<String, String> onBadRequest(RuntimeException e) {
        return Map.of("error", "bad_request");
    }
}
