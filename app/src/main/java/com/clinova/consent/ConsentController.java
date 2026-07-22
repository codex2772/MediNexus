package com.clinova.consent;

import com.clinova.consent.ConsentService.CaptureConsentCommand;
import com.clinova.consent.ConsentService.WithdrawConsentCommand;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Consent capture/withdrawal endpoints (ADR-0019). Staff-mediated: RECEPTIONIST/ORGADMIN acting in the
 * given facility (RBAC/ABAC via {@code canManageConsent}, the {@code canManageLead} pattern). There is no
 * self-service subject-facing endpoint yet — "withdrawal as easy as granting" is satisfied for staff
 * only, deferred for the data principal (ADR-0019).
 */
@RestController
@RequestMapping("/api/consents")
public class ConsentController {

    public record CaptureRequest(@NotNull ConsentSubjectType subjectType, @NotNull UUID subjectId,
                                 @NotNull ConsentPurpose purpose, CapturedVia capturedVia, String noticeVersion,
                                 @NotNull UUID facilityId) {
    }

    public record WithdrawRequest(@NotNull ConsentSubjectType subjectType, @NotNull UUID subjectId,
                                  @NotNull ConsentPurpose purpose, CapturedVia capturedVia, String noticeVersion,
                                  @NotNull UUID facilityId) {
    }

    public record IdResponse(UUID id) {
    }

    private final ConsentService consent;

    public ConsentController(ConsentService consent) {
        this.consent = consent;
    }

    @PreAuthorize("@access.canManageConsent(#request.facilityId())")
    @PostMapping("/capture")
    public ResponseEntity<IdResponse> capture(@RequestBody CaptureRequest request) {
        UUID id = consent.capture(new CaptureConsentCommand(request.subjectType(), request.subjectId(),
                request.purpose(), request.capturedVia(), request.noticeVersion(), request.facilityId()));
        return ResponseEntity.status(HttpStatus.CREATED).body(new IdResponse(id));
    }

    @PreAuthorize("@access.canManageConsent(#request.facilityId())")
    @PostMapping("/withdraw")
    public ResponseEntity<IdResponse> withdraw(@RequestBody WithdrawRequest request) {
        UUID id = consent.withdraw(new WithdrawConsentCommand(request.subjectType(), request.subjectId(),
                request.purpose(), request.capturedVia(), request.noticeVersion(), request.facilityId()));
        return ResponseEntity.status(HttpStatus.CREATED).body(new IdResponse(id));
    }
}
