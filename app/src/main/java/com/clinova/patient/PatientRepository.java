package com.clinova.patient;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PatientRepository extends JpaRepository<Patient, UUID> {

    /**
     * Exact phone match via the deterministic blind index (ADR-0020 §4) — the encrypted {@code phone}
     * column is non-deterministic and can't be equality-searched. RLS-scoped, so this only ever matches
     * within one clinic.
     */
    Optional<Patient> findFirstByPhoneBidx(String phoneBidx);

    /**
     * Most-recently-registered patients for the current tenant (RLS-scoped). Capped at 200 —
     * <b>real pagination + a searchable read model are backend follow-ups</b> (ADR-0027 Step 9): names are
     * encrypted at rest so they can't be SQL-searched, so server-side name search needs a CQRS read model
     * (ADR-0007) or searchable-encryption, neither of which exists yet.
     */
    List<Patient> findTop200ByOrderByCreatedAtDesc();

    /** All patients matching an exact phone (via blind index), newest first. RLS-scoped. */
    List<Patient> findByPhoneBidxOrderByCreatedAtDesc(String phoneBidx);
}
