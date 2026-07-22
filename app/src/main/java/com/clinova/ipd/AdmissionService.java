package com.clinova.ipd;

import com.clinova.iam.UserDirectory;
import com.clinova.ipd.IpdExceptions.AdmissionNotActiveException;
import com.clinova.ipd.IpdExceptions.BedUnavailableException;
import com.clinova.ipd.IpdExceptions.FacilityMismatchException;
import com.clinova.ipd.IpdExceptions.InvalidIpdRequestException;
import com.clinova.ipd.IpdExceptions.NotFoundException;
import com.clinova.patient.PatientDirectory;
import com.clinova.shared.TenantContext;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Inpatient occupancy (ADR-0023): admit, transfer, discharge. The concurrency spine mirrors ADR-0014 —
 * a bed's VACANT↔OCCUPIED transition is an optimistic {@code @Version} compare-and-set; the database
 * rejects the second writer (backed by the {@code bed_assignment} active-uniqueness index). Every operation
 * is one transaction, so a lost race rolls back the whole thing — no committed state ever shows a patient
 * in two beds or zero beds, and no bed is double-occupied.
 *
 * <p>References are resolved via existing public directories (one-way {@code ipd → patient}, {@code → iam}).
 */
@Service
public class AdmissionService {

    public record AdmitCommand(UUID patientId, UUID admittingDoctorUserId, UUID bedId, UUID facilityId,
                               String admissionReason) {
    }

    public record TransferCommand(UUID admissionId, UUID targetBedId, UUID facilityId) {
    }

    public record DischargeCommand(UUID admissionId, UUID facilityId) {
    }

    private final AdmissionRepository admissions;
    private final BedRepository beds;
    private final BedAssignmentRepository assignments;
    private final PatientDirectory patients;
    private final UserDirectory users;
    private final ApplicationEventPublisher events;

    public AdmissionService(AdmissionRepository admissions, BedRepository beds, BedAssignmentRepository assignments,
                            PatientDirectory patients, UserDirectory users, ApplicationEventPublisher events) {
        this.admissions = admissions;
        this.beds = beds;
        this.assignments = assignments;
        this.patients = patients;
        this.users = users;
        this.events = events;
    }

    /** Admit a patient to a VACANT bed. One winner under concurrency; the loser gets a 409. */
    @Transactional
    public UUID admit(AdmitCommand command) {
        UUID tenantId = requireTenant();
        UUID actor = TenantContext.getActor();
        if (patients.findPatientName(command.patientId()).isEmpty()) {
            throw new NotFoundException("Patient", command.patientId());
        }
        if (!users.exists(command.admittingDoctorUserId())) {
            throw new NotFoundException("Admitting doctor", command.admittingDoctorUserId());
        }
        Bed bed = beds.findById(command.bedId()).orElseThrow(() -> new NotFoundException("Bed", command.bedId()));
        requireFacility(bed.getFacilityId(), command.facilityId(), command.bedId());

        bed.occupy(); // in-memory VACANT→OCCUPIED (throws if already OCCUPIED)
        UUID admissionId = UUID.randomUUID();
        Admission admission = new Admission(admissionId, tenantId, command.patientId(),
                command.admittingDoctorUserId(), command.facilityId(), command.bedId(), command.admissionReason());
        BedAssignment assignment = new BedAssignment(UUID.randomUUID(), tenantId, admissionId, command.bedId());
        try {
            beds.saveAndFlush(bed);                 // @Version — the double-occupancy guard (ADR-0023 §2)
            admissions.save(admission);
            assignments.saveAndFlush(assignment);   // active-uniqueness backstop
        } catch (OptimisticLockingFailureException | DataIntegrityViolationException e) {
            throw new BedUnavailableException(command.bedId());
        }

        events.publishEvent(new PatientAdmitted(tenantId, actor, admissionId, command.patientId(),
                command.bedId(), command.admittingDoctorUserId(), Instant.now(),
                Map.of("patientId", command.patientId().toString(), "bedId", command.bedId().toString())));
        return admissionId;
    }

    /**
     * Move an admitted patient to another VACANT bed — atomic (ADR-0023 §4). Closes the current assignment,
     * opens a new one, vacates the source and occupies the target, and repoints the admission — all in one
     * transaction. Two transfers to the same target: one wins the target's {@code @Version}; the loser's
     * entire transaction rolls back, so its patient stays in its source bed.
     */
    @Transactional
    public void transfer(TransferCommand command) {
        UUID tenantId = requireTenant();
        UUID actor = TenantContext.getActor();
        Admission admission = admissions.findById(command.admissionId())
                .orElseThrow(() -> new NotFoundException("Admission", command.admissionId()));
        requireFacility(admission.getFacilityId(), command.facilityId(), command.admissionId());
        if (admission.getStatus() != AdmissionStatus.ADMITTED) {
            throw new AdmissionNotActiveException(command.admissionId());
        }
        UUID sourceBedId = admission.getCurrentBedId();
        if (command.targetBedId().equals(sourceBedId)) {
            throw new InvalidIpdRequestException("Target bed is the current bed");
        }
        Bed target = beds.findById(command.targetBedId())
                .orElseThrow(() -> new NotFoundException("Bed", command.targetBedId()));
        requireFacility(target.getFacilityId(), command.facilityId(), command.targetBedId());
        Bed source = beds.findById(sourceBedId).orElseThrow(() -> new NotFoundException("Bed", sourceBedId));
        BedAssignment open = assignments.findFirstByAdmissionIdAndToTsIsNull(command.admissionId())
                .orElseThrow(() -> new AdmissionNotActiveException(command.admissionId()));

        target.occupy();
        source.vacate();
        open.close();
        BedAssignment next = new BedAssignment(UUID.randomUUID(), tenantId, command.admissionId(), command.targetBedId());
        admission.moveTo(command.targetBedId());
        try {
            beds.saveAndFlush(target);              // @Version — target contention (one winner)
            beds.saveAndFlush(source);              // @Version — source vacate
            assignments.save(open);                 // close current
            assignments.saveAndFlush(next);         // active-uniqueness backstop
            admissions.saveAndFlush(admission);     // @Version — admission lifecycle
        } catch (OptimisticLockingFailureException | DataIntegrityViolationException e) {
            throw new BedUnavailableException(command.targetBedId());
        }

        events.publishEvent(new PatientTransferred(tenantId, actor, command.admissionId(), sourceBedId,
                command.targetBedId(), Instant.now(),
                Map.of("fromBedId", String.valueOf(sourceBedId), "toBedId", command.targetBedId().toString())));
    }

    /** Discharge — terminal + immutable (ADR-0023 §5). Vacates the bed and closes the assignment. */
    @Transactional
    public void discharge(DischargeCommand command) {
        UUID tenantId = requireTenant();
        UUID actor = TenantContext.getActor();
        Admission admission = admissions.findById(command.admissionId())
                .orElseThrow(() -> new NotFoundException("Admission", command.admissionId()));
        requireFacility(admission.getFacilityId(), command.facilityId(), command.admissionId());
        if (admission.getStatus() != AdmissionStatus.ADMITTED) {
            throw new AdmissionNotActiveException(command.admissionId());
        }
        UUID bedId = admission.getCurrentBedId();
        Bed bed = beds.findById(bedId).orElseThrow(() -> new NotFoundException("Bed", bedId));
        BedAssignment open = assignments.findFirstByAdmissionIdAndToTsIsNull(command.admissionId())
                .orElseThrow(() -> new AdmissionNotActiveException(command.admissionId()));

        bed.vacate();
        open.close();
        admission.discharge();
        try {
            beds.saveAndFlush(bed);
            assignments.save(open);
            admissions.saveAndFlush(admission);
        } catch (OptimisticLockingFailureException e) {
            throw new AdmissionNotActiveException(command.admissionId());
        }

        events.publishEvent(new PatientDischarged(tenantId, actor, command.admissionId(), admission.getPatientId(),
                bedId, Instant.now(), Map.of("bedId", String.valueOf(bedId), "status", "DISCHARGED")));
    }

    private void requireFacility(UUID resourceFacility, UUID requestFacility, UUID resourceId) {
        if (resourceFacility == null || !resourceFacility.equals(requestFacility)) {
            throw new FacilityMismatchException(resourceId);
        }
    }

    private static UUID requireTenant() {
        UUID tenantId = TenantContext.getTenant();
        if (tenantId == null) {
            throw new IllegalStateException("No tenant bound to the current request");
        }
        return tenantId;
    }
}
