package com.clinova.ipd;

import com.clinova.crypto.EncryptedStringConverter;
import com.clinova.ipd.IpdExceptions.AdmissionNotActiveException;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Filter;

/**
 * An inpatient admission (ADR-0023): a patient, admitted under a doctor, occupying a bed from
 * {@code admittedAt} until discharge. {@code current_bed_id} is a denormalized pointer to the active bed;
 * the authoritative history is the append-only {@code BedAssignment} stream. DISCHARGED is terminal and
 * immutable (like a COMPLETED encounter, ADR-0016). {@code @Version} guards its lifecycle transition.
 *
 * <p>{@code admissionReason} is clinical free-text → encrypted at rest (ADR-0020) and kept out of event
 * payloads (ADR-0021). Tenant-scoped: RLS + {@code tenantFilter}.
 */
@Entity
@Table(name = "admission")
@Filter(name = "tenantFilter", condition = "tenant_id = :tenantId")
public class Admission {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "patient_id", nullable = false, updatable = false)
    private UUID patientId;

    @Column(name = "admitting_doctor_user_id", nullable = false, updatable = false)
    private UUID admittingDoctorUserId;

    @Column(name = "facility_id", nullable = false, updatable = false)
    private UUID facilityId;

    @Column(name = "current_bed_id")
    private UUID currentBedId;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "admission_reason")
    private String admissionReason;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private AdmissionStatus status;

    @Column(name = "admitted_at", nullable = false, updatable = false)
    private Instant admittedAt;

    @Column(name = "discharged_at")
    private Instant dischargedAt;

    @Version
    @Column(nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected Admission() {
    }

    public Admission(UUID id, UUID tenantId, UUID patientId, UUID admittingDoctorUserId, UUID facilityId,
                     UUID bedId, String admissionReason) {
        this.id = id;
        this.tenantId = tenantId;
        this.patientId = patientId;
        this.admittingDoctorUserId = admittingDoctorUserId;
        this.facilityId = facilityId;
        this.currentBedId = bedId;
        this.admissionReason = admissionReason;
        this.status = AdmissionStatus.ADMITTED;
        this.admittedAt = Instant.now();
    }

    private void requireActive() {
        if (this.status != AdmissionStatus.ADMITTED) {
            throw new AdmissionNotActiveException(this.id);
        }
    }

    /** Repoint to the new bed on transfer (admission must be active). */
    public void moveTo(UUID bedId) {
        requireActive();
        this.currentBedId = bedId;
    }

    /** Terminal discharge — immutable afterwards (ADR-0023 §5). */
    public void discharge() {
        requireActive();
        this.status = AdmissionStatus.DISCHARGED;
        this.currentBedId = null;
        this.dischargedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public UUID getPatientId() {
        return patientId;
    }

    public UUID getFacilityId() {
        return facilityId;
    }

    public UUID getCurrentBedId() {
        return currentBedId;
    }

    public AdmissionStatus getStatus() {
        return status;
    }
}
