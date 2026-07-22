package com.clinova.ipd;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Filter;

/**
 * Append-only occupancy history (ADR-0023 §1): admission {@code X} occupied bed {@code B} from
 * {@code from_ts} to {@code to_ts} ({@code NULL} = the current/active assignment). A transfer closes the
 * open assignment (sets {@code to_ts}) and opens a new one. The DB backstop
 * {@code UNIQUE(tenant_id, bed_id) WHERE to_ts IS NULL} makes double-occupancy structurally impossible.
 * Tenant-scoped: RLS + {@code tenantFilter}.
 */
@Entity
@Table(name = "bed_assignment")
@Filter(name = "tenantFilter", condition = "tenant_id = :tenantId")
public class BedAssignment {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "admission_id", nullable = false, updatable = false)
    private UUID admissionId;

    @Column(name = "bed_id", nullable = false, updatable = false)
    private UUID bedId;

    @Column(name = "from_ts", nullable = false, updatable = false)
    private Instant fromTs;

    @Column(name = "to_ts")
    private Instant toTs;

    protected BedAssignment() {
    }

    public BedAssignment(UUID id, UUID tenantId, UUID admissionId, UUID bedId) {
        this.id = id;
        this.tenantId = tenantId;
        this.admissionId = admissionId;
        this.bedId = bedId;
        this.fromTs = Instant.now();
    }

    /** Close the active assignment (transfer/discharge). */
    public void close() {
        this.toTs = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getBedId() {
        return bedId;
    }

    public Instant getFromTs() {
        return fromTs;
    }

    public Instant getToTs() {
        return toTs;
    }
}
