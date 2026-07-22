package com.clinova.consent;

import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Consent's public read API — the gate other modules query (ADR-0019). Communication depends on this to
 * decide, immediately before every send, whether a given purpose is permitted; consent knows nothing of
 * communication (one-way, verified by {@code ApplicationModules.verify()}).
 *
 * <p><b>v1 semantics are opt-out-preserving (ADR-0019, flagged):</b> a send is permitted unless consent
 * for that purpose has been explicitly <b>withdrawn</b> — absence of any record permits contact. Strict
 * opt-in (require an affirmative {@code GRANTED} record) is deferred until consent capture exists at every
 * subject-creation entry point.
 */
@Service
public class ConsentDirectory {

    private final ConsentRecordRepository records;

    public ConsentDirectory(ConsentRecordRepository records) {
        this.records = records;
    }

    /** True unless the latest record for {@code (subject, purpose)} is WITHDRAWN. RLS-scoped. */
    @Transactional(readOnly = true)
    public boolean mayContact(ConsentSubjectType subjectType, UUID subjectId, ConsentPurpose purpose) {
        return currentStatus(subjectType, subjectId, purpose)
                .map(status -> status != ConsentStatus.WITHDRAWN)
                .orElse(true);
    }

    /** The effective (latest) consent status for this purpose, if any record exists. RLS-scoped. */
    @Transactional(readOnly = true)
    public Optional<ConsentStatus> currentStatus(ConsentSubjectType subjectType, UUID subjectId, ConsentPurpose purpose) {
        return records.findFirstBySubjectTypeAndSubjectIdAndPurposeOrderByCapturedAtDesc(subjectType, subjectId, purpose)
                .map(ConsentRecord::getStatus);
    }
}
