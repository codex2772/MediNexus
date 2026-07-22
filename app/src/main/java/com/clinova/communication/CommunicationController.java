package com.clinova.communication;

import com.clinova.communication.CommunicationExceptions.NoRecipientPhoneException;
import com.clinova.communication.CommunicationExceptions.OutsideSendWindowException;
import com.clinova.communication.CommunicationExceptions.RecipientNotFoundException;
import com.clinova.communication.CommunicationExceptions.RecipientOptedOutException;
import com.clinova.communication.MessagingService.SendLeadFollowUpCommand;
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
 * Outbound-messaging endpoints (ADR-0018). Manual sends are front-desk/growth work, so RBAC/ABAC reuses
 * the {@code canManageLead} predicate (ADR-0015) — RECEPTIONIST/ORGADMIN acting in the target facility.
 * Automated reminders have no endpoint: they are system-triggered by the poller.
 */
@RestController
@RequestMapping("/api/communications")
public class CommunicationController {

    public record LeadFollowUpRequest(@NotNull UUID leadId, MessageChannel channel, @NotNull UUID facilityId) {
    }

    public record IdResponse(UUID id) {
    }

    private final MessagingService messaging;

    public CommunicationController(MessagingService messaging) {
        this.messaging = messaging;
    }

    @PreAuthorize("@access.canManageLead(#request.facilityId())")
    @PostMapping("/lead-follow-up")
    public ResponseEntity<IdResponse> sendLeadFollowUp(@RequestBody LeadFollowUpRequest request) {
        UUID id = messaging.sendLeadFollowUp(
                new SendLeadFollowUpCommand(request.leadId(), request.channel(), request.facilityId()));
        return ResponseEntity.status(HttpStatus.CREATED).body(new IdResponse(id));
    }

    @ExceptionHandler(RecipientNotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public Map<String, String> onNotFound(RecipientNotFoundException e) {
        return Map.of("error", "recipient_not_found");
    }

    @ExceptionHandler(RecipientOptedOutException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public Map<String, String> onOptedOut(RecipientOptedOutException e) {
        return Map.of("error", "recipient_opted_out");
    }

    @ExceptionHandler(OutsideSendWindowException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public Map<String, String> onOutsideWindow(OutsideSendWindowException e) {
        return Map.of("error", "outside_send_window");
    }

    @ExceptionHandler({NoRecipientPhoneException.class, IllegalArgumentException.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Map<String, String> onBadRequest(RuntimeException e) {
        return Map.of("error", "bad_request");
    }
}
