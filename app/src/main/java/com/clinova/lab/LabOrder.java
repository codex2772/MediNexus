package com.clinova.lab;

import com.clinova.lab.LabExceptions.InvalidLabTransitionException;
import jakarta.persistence.Column;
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
 * A lab order raised against an encounter (ADR-0026 §1). Current-state {@code status} + append-only result
 * history ({@link LabResult}); the ordered tests are append-only {@link LabOrderItem} lines snapshotted for
 * billing. Links to the originating encounter by <b>reference</b> ({@code encounter_id}) — no clinical
 * free-text is copied here. {@code @Version} makes each status transition a single-winner race (the DB rejects
 * the second technician), same as ADR-0023's bed transitions. {@code REPORTED}/{@code CANCELLED} are terminal.
 */
@Entity
@Table(name = "lab_order")
@Filter(name = "tenantFilter", condition = "tenant_id = :tenantId")
public class LabOrder {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "facility_id", nullable = false, updatable = false)
    private UUID facilityId;

    @Column(name = "encounter_id", nullable = false, updatable = false)
    private UUID encounterId;

    @Column(name = "patient_id", nullable = false, updatable = false)
    private UUID patientId;

    @Column(name = "ordering_doctor_user_id", nullable = false, updatable = false)
    private UUID orderingDoctorUserId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private LabOrderStatus status;

    @Column(name = "ordered_at", nullable = false, updatable = false)
    private Instant orderedAt = Instant.now();

    @Column(name = "collected_at")
    private Instant collectedAt;

    @Column(name = "resulted_at")
    private Instant resultedAt;

    @Column(name = "reported_at")
    private Instant reportedAt;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Version
    @Column(nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected LabOrder() {
    }

    public LabOrder(UUID id, UUID tenantId, UUID facilityId, UUID encounterId, UUID patientId,
                    UUID orderingDoctorUserId) {
        this.id = id;
        this.tenantId = tenantId;
        this.facilityId = facilityId;
        this.encounterId = encounterId;
        this.patientId = patientId;
        this.orderingDoctorUserId = orderingDoctorUserId;
        this.status = LabOrderStatus.ORDERED;
    }

    /** ORDERED → COLLECTED (sample taken). */
    public void collectSample() {
        requireStatus(LabOrderStatus.ORDERED, "collect a sample");
        this.status = LabOrderStatus.COLLECTED;
        this.collectedAt = Instant.now();
    }

    /** COLLECTED → RESULTED (results entered). The versioned transition — one technician wins under contention. */
    public void markResulted() {
        requireStatus(LabOrderStatus.COLLECTED, "enter results");
        this.status = LabOrderStatus.RESULTED;
        this.resultedAt = Instant.now();
    }

    /** RESULTED → REPORTED. The immutable clinical sign-off — corrections are new appended results, not edits. */
    public void report() {
        requireStatus(LabOrderStatus.RESULTED, "report");
        this.status = LabOrderStatus.REPORTED;
        this.reportedAt = Instant.now();
    }

    /** ORDERED/COLLECTED → CANCELLED. Only before results exist. */
    public void cancel() {
        if (status != LabOrderStatus.ORDERED && status != LabOrderStatus.COLLECTED) {
            throw new InvalidLabTransitionException(id, "cannot cancel a " + status + " order");
        }
        this.status = LabOrderStatus.CANCELLED;
        this.cancelledAt = Instant.now();
    }

    /** An amendment (ADR-0026 §1) may only be appended to a REPORTED order; it does not change the status. */
    public void assertAmendable() {
        if (status != LabOrderStatus.REPORTED) {
            throw new InvalidLabTransitionException(id, "only a REPORTED order can be amended");
        }
    }

    private void requireStatus(LabOrderStatus required, String action) {
        if (status != required) {
            throw new InvalidLabTransitionException(id, "cannot " + action + " a " + status + " order");
        }
    }

    public UUID getId() {
        return id;
    }

    public UUID getFacilityId() {
        return facilityId;
    }

    public UUID getPatientId() {
        return patientId;
    }

    public UUID getEncounterId() {
        return encounterId;
    }

    public LabOrderStatus getStatus() {
        return status;
    }
}
