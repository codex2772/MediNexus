package com.clinova.ipd;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * IPD's public read API (ADR-0024). Lets billing read an admission's occupancy history — the bed-day
 * charge basis — without reaching into IPD internals, exactly as billing reads {@code EncounterDirectory}
 * (one-way {@code billing → ipd}). Returns each stay segment with its ward type + duration, in stay order.
 */
@Service
public class IpdDirectory {

    /** One occupancy segment: the ward type occupied and the interval. {@code toTs} is set once closed. */
    public record StaySegment(WardType wardType, Instant fromTs, Instant toTs) {
    }

    /** An admission's stay as billing sees it. */
    public record InpatientStay(UUID admissionId, UUID patientId, UUID facilityId, List<StaySegment> segments) {
    }

    private final AdmissionRepository admissions;
    private final BedAssignmentRepository assignments;
    private final BedRepository beds;
    private final WardRepository wards;

    public IpdDirectory(AdmissionRepository admissions, BedAssignmentRepository assignments,
                        BedRepository beds, WardRepository wards) {
        this.admissions = admissions;
        this.assignments = assignments;
        this.beds = beds;
        this.wards = wards;
    }

    @Transactional(readOnly = true)
    public Optional<InpatientStay> findStay(UUID admissionId) {
        return admissions.findById(admissionId).map(admission -> {
            List<StaySegment> segments = assignments.findByAdmissionIdOrderByFromTsAsc(admissionId).stream()
                    .map(a -> new StaySegment(wardTypeOf(a.getBedId()), a.getFromTs(), a.getToTs()))
                    .toList();
            return new InpatientStay(admission.getId(), admission.getPatientId(), admission.getFacilityId(), segments);
        });
    }

    private WardType wardTypeOf(UUID bedId) {
        Bed bed = beds.findById(bedId).orElseThrow(() -> new IllegalStateException("Bed missing: " + bedId));
        return wards.findById(bed.getWardId())
                .orElseThrow(() -> new IllegalStateException("Ward missing for bed: " + bedId))
                .getWardType();
    }
}
