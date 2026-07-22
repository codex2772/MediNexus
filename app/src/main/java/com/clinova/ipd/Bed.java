package com.clinova.ipd;

import com.clinova.ipd.IpdExceptions.BedUnavailableException;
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
 * A bed within a ward (ADR-0023). Its {@code state} is the current occupancy; the {@code @Version} guards
 * the VACANT↔OCCUPIED transition under concurrency exactly as {@code AppointmentSlot} does (ADR-0014) — the
 * database rejects the second writer. {@code facility_id} is denormalized from the ward (a bed never moves
 * wards) so the ABAC facility check needs no join. Tenant-scoped: RLS + {@code tenantFilter}.
 */
@Entity
@Table(name = "bed")
@Filter(name = "tenantFilter", condition = "tenant_id = :tenantId")
public class Bed {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "ward_id", nullable = false, updatable = false)
    private UUID wardId;

    @Column(name = "facility_id", nullable = false, updatable = false)
    private UUID facilityId;

    @Column(nullable = false)
    private String identifier;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private BedState state;

    /** Optimistic lock — the double-occupancy guard (ADR-0023 §2, analogous to ADR-0014). */
    @Version
    @Column(nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected Bed() {
    }

    public Bed(UUID id, UUID tenantId, UUID wardId, UUID facilityId, String identifier) {
        this.id = id;
        this.tenantId = tenantId;
        this.wardId = wardId;
        this.facilityId = facilityId;
        this.identifier = identifier;
        this.state = BedState.VACANT;
    }

    /** VACANT → OCCUPIED. In-memory invariant; the {@code @Version} guard settles concurrent races. */
    public void occupy() {
        if (this.state != BedState.VACANT) {
            throw new BedUnavailableException(this.id);
        }
        this.state = BedState.OCCUPIED;
    }

    /** OCCUPIED → VACANT. */
    public void vacate() {
        if (this.state != BedState.OCCUPIED) {
            throw new BedUnavailableException(this.id);
        }
        this.state = BedState.VACANT;
    }

    public UUID getId() {
        return id;
    }

    public UUID getWardId() {
        return wardId;
    }

    public UUID getFacilityId() {
        return facilityId;
    }

    public BedState getState() {
        return state;
    }
}
