package com.clinova.pharmacy;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Filter;

/**
 * On-hand stock quantity for a {@code (medicine, facility)} (ADR-0025 §1). A single quantity — batches/expiry
 * are deferred (§1). The overselling guard is NOT on this entity: decrement is a conditional {@code UPDATE
 * … WHERE quantity >= :n} (§2), and {@code CHECK (quantity >= 0)} in the schema makes negative stock
 * structurally impossible. Tenant/facility-scoped: RLS + tenantFilter.
 */
@Entity
@Table(name = "stock")
@Filter(name = "tenantFilter", condition = "tenant_id = :tenantId")
public class Stock {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "facility_id", nullable = false, updatable = false)
    private UUID facilityId;

    @Column(name = "medicine_id", nullable = false, updatable = false)
    private UUID medicineId;

    @Column(nullable = false)
    private int quantity;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected Stock() {
    }

    public Stock(UUID id, UUID tenantId, UUID facilityId, UUID medicineId, int quantity) {
        this.id = id;
        this.tenantId = tenantId;
        this.facilityId = facilityId;
        this.medicineId = medicineId;
        this.quantity = quantity;
    }

    public UUID getId() {
        return id;
    }

    public int getQuantity() {
        return quantity;
    }
}
