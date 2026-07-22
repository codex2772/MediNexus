package com.clinova.consent;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ConsentRecordRepository extends JpaRepository<ConsentRecord, UUID> {

    /** Effective consent = the most recent record for this {@code (subject, purpose)} (ADR-0019). RLS-scoped. */
    Optional<ConsentRecord> findFirstBySubjectTypeAndSubjectIdAndPurposeOrderByCapturedAtDesc(
            ConsentSubjectType subjectType, UUID subjectId, ConsentPurpose purpose);
}
