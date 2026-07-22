package com.clinova.ipd;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BedAssignmentRepository extends JpaRepository<BedAssignment, UUID> {

    /** The active (open) assignment for an admission — its current bed. RLS-scoped. */
    Optional<BedAssignment> findFirstByAdmissionIdAndToTsIsNull(UUID admissionId);

    /** The full occupancy history for an admission, in stay order — the bed-day charge basis (ADR-0024). */
    List<BedAssignment> findByAdmissionIdOrderByFromTsAsc(UUID admissionId);
}
