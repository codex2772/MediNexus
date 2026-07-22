package com.clinova.pharmacy;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Filter;

/**
 * A dispensing transaction (ADR-0025 §3): one or more medicines dispensed against a prescription. Links to
 * the originating Encounter by <b>reference</b> ({@code encounter_id}) — the Rx free-text is NOT copied here
 * (it stays encrypted on the encounter, ADR-0020/0021). The per-medicine lines are append-only
 * {@link DispenseRecord}s. Tenant/facility-scoped: RLS + tenantFilter.
 */
@Entity
@Table(name = "dispense")
@Filter(name = "tenantFilter", condition = "tenant_id = :tenantId")
public class Dispense {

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

    @Column(name = "dispensed_by", updatable = false)
    private UUID dispensedBy;

    @Column(name = "dispensed_at", nullable = false, updatable = false)
    private Instant dispensedAt = Instant.now();

    protected Dispense() {
    }

    public Dispense(UUID id, UUID tenantId, UUID facilityId, UUID encounterId, UUID patientId, UUID dispensedBy) {
        this.id = id;
        this.tenantId = tenantId;
        this.facilityId = facilityId;
        this.encounterId = encounterId;
        this.patientId = patientId;
        this.dispensedBy = dispensedBy;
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
}
