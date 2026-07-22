package com.clinova.pharmacy;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Filter;

/**
 * An append-only stock-in record (ADR-0025 §2): stock received for a medicine at a facility. Deliberately a
 * simple recorded event — supplier / purchase-order / procurement workflow is a deferred seam. Tenant/
 * facility-scoped: RLS + tenantFilter.
 */
@Entity
@Table(name = "stock_receipt")
@Filter(name = "tenantFilter", condition = "tenant_id = :tenantId")
public class StockReceipt {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "facility_id", nullable = false, updatable = false)
    private UUID facilityId;

    @Column(name = "medicine_id", nullable = false, updatable = false)
    private UUID medicineId;

    @Column(nullable = false, updatable = false)
    private int quantity;

    @Column(name = "received_by", updatable = false)
    private UUID receivedBy;

    @Column(name = "received_at", nullable = false, updatable = false)
    private Instant receivedAt = Instant.now();

    protected StockReceipt() {
    }

    public StockReceipt(UUID id, UUID tenantId, UUID facilityId, UUID medicineId, int quantity, UUID receivedBy) {
        this.id = id;
        this.tenantId = tenantId;
        this.facilityId = facilityId;
        this.medicineId = medicineId;
        this.quantity = quantity;
        this.receivedBy = receivedBy;
    }

    public UUID getId() {
        return id;
    }
}
