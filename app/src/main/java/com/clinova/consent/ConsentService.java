package com.clinova.consent;

import com.clinova.shared.TenantContext;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Records purpose-based consent (ADR-0019). Both operations are <b>appends</b> — a grant or a withdrawal
 * is a new {@link ConsentRecord}, never a mutation of a prior one — so the full history (the compliance
 * evidence) is preserved. Every write emits {@link ConsentRecorded} on the audit rail.
 *
 * <p>Staff-mediated in v1 (no self-service portal yet, ADR-0019): the acting staff member is taken from
 * {@link TenantContext}. Withdrawal is as easy as granting <i>for staff</i> — the self-service half is
 * deferred.
 */
@Service
public class ConsentService {

    /** {@code noticeVersion}/{@code capturedVia} may be null → the service fills defaults. */
    public record CaptureConsentCommand(ConsentSubjectType subjectType, UUID subjectId, ConsentPurpose purpose,
                                        CapturedVia capturedVia, String noticeVersion, UUID facilityId) {
    }

    public record WithdrawConsentCommand(ConsentSubjectType subjectType, UUID subjectId, ConsentPurpose purpose,
                                         CapturedVia capturedVia, String noticeVersion, UUID facilityId) {
    }

    private final ConsentRecordRepository records;
    private final ApplicationEventPublisher events;
    private final String defaultNoticeVersion;

    public ConsentService(ConsentRecordRepository records, ApplicationEventPublisher events,
                          @Value("${clinova.consent.notice-version:v1-2026-07}") String defaultNoticeVersion) {
        this.records = records;
        this.events = events;
        this.defaultNoticeVersion = defaultNoticeVersion;
    }

    @Transactional
    public UUID capture(CaptureConsentCommand command) {
        return append(command.subjectType(), command.subjectId(), command.purpose(), ConsentStatus.GRANTED,
                command.capturedVia(), command.noticeVersion());
    }

    @Transactional
    public UUID withdraw(WithdrawConsentCommand command) {
        return append(command.subjectType(), command.subjectId(), command.purpose(), ConsentStatus.WITHDRAWN,
                command.capturedVia(), command.noticeVersion());
    }

    private UUID append(ConsentSubjectType subjectType, UUID subjectId, ConsentPurpose purpose,
                        ConsentStatus status, CapturedVia capturedVia, String noticeVersion) {
        UUID tenantId = requireTenant();
        UUID actor = TenantContext.getActor();
        CapturedVia via = capturedVia != null ? capturedVia : CapturedVia.RECEPTION_VERBAL;
        String notice = (noticeVersion != null && !noticeVersion.isBlank()) ? noticeVersion : defaultNoticeVersion;

        UUID id = UUID.randomUUID();
        records.save(new ConsentRecord(id, tenantId, subjectType, subjectId, purpose, status, via, actor, notice));

        events.publishEvent(new ConsentRecorded(tenantId, actor, id, subjectType, subjectId, purpose, status,
                Instant.now(), Map.of(
                        "subjectType", subjectType.name(),
                        "subjectId", String.valueOf(subjectId),
                        "purpose", purpose.name(),
                        "status", status.name(),
                        "capturedVia", via.name(),
                        "noticeVersion", notice)));
        return id;
    }

    private static UUID requireTenant() {
        UUID tenantId = TenantContext.getTenant();
        if (tenantId == null) {
            throw new IllegalStateException("No tenant bound to the current transaction");
        }
        return tenantId;
    }
}
