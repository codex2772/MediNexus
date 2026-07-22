package com.clinova.scheduling;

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
 * The bookable slot — a single stateful aggregate (ADR-0014). Provider is referenced by the iam user's
 * id (ROLE_DOCTOR); scheduling holds no identity of its own. Tenant-scoped: RLS + the shared
 * {@code tenantFilter} (defined once on Patient). Booking is a version-guarded compare-and-set.
 */
@Entity
@Table(name = "appointment_slot")
@Filter(name = "tenantFilter", condition = "tenant_id = :tenantId")
public class AppointmentSlot {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "provider_user_id", nullable = false)
    private UUID providerUserId;

    @Column(name = "facility_id", nullable = false)
    private UUID facilityId;

    @Column(name = "department_id")
    private UUID departmentId;

    @Column(name = "start_at", nullable = false)
    private Instant startAt;

    @Column(name = "end_at", nullable = false)
    private Instant endAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private SlotState state;

    @Column(name = "patient_id")
    private UUID patientId;

    @Column(name = "booked_by")
    private UUID bookedBy;

    @Enumerated(EnumType.STRING)
    @Column(name = "booked_via")
    private BookedVia bookedVia;

    @Column(name = "booked_at")
    private Instant bookedAt;

    /** Optimistic lock — the concurrency guard (ADR-0014). */
    @Version
    @Column(nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected AppointmentSlot() {
    }

    /** Opens a bookable slot (availability). */
    public static AppointmentSlot open(UUID id, UUID tenantId, UUID providerUserId, UUID facilityId,
                                       UUID departmentId, Instant startAt, Instant endAt) {
        AppointmentSlot slot = new AppointmentSlot();
        slot.id = id;
        slot.tenantId = tenantId;
        slot.providerUserId = providerUserId;
        slot.facilityId = facilityId;
        slot.departmentId = departmentId;
        slot.startAt = startAt;
        slot.endAt = endAt;
        slot.state = SlotState.OPEN;
        return slot;
    }

    /** Transitions OPEN -> BOOKED. Invariant enforced in-memory; the @Version guard settles concurrent races. */
    public void book(UUID patientId, UUID bookedBy, BookedVia bookedVia) {
        if (this.state != SlotState.OPEN) {
            throw new SlotAlreadyBookedException(this.id);
        }
        this.state = SlotState.BOOKED;
        this.patientId = patientId;
        this.bookedBy = bookedBy;
        this.bookedVia = bookedVia;
        this.bookedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public UUID getProviderUserId() {
        return providerUserId;
    }

    public UUID getFacilityId() {
        return facilityId;
    }

    public Instant getStartAt() {
        return startAt;
    }

    public Instant getEndAt() {
        return endAt;
    }

    public SlotState getState() {
        return state;
    }

    public UUID getPatientId() {
        return patientId;
    }

    public BookedVia getBookedVia() {
        return bookedVia;
    }
}
