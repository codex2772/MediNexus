package com.clinova.pharmacy;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Filter;

/**
 * An append-only dispensed line (ADR-0025 §2) — one medicine + quantity within a {@link Dispense}. Pricing
 * and GST config are <b>snapshotted at dispense time</b> so the resulting bill reflects what was dispensed
 * at that price (billing reads these, no re-lookup). Same append-only pattern as Payment / BedAssignment.
 * Tenant-scoped: RLS + tenantFilter.
 */
@Entity
@Table(name = "dispense_record")
@Filter(name = "tenantFilter", condition = "tenant_id = :tenantId")
public class DispenseRecord {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "dispense_id", nullable = false, updatable = false)
    private UUID dispenseId;

    @Column(name = "medicine_id", nullable = false, updatable = false)
    private UUID medicineId;

    @Column(nullable = false, updatable = false)
    private int quantity;

    @Column(name = "unit_price_paise", nullable = false, updatable = false)
    private long unitPricePaise;

    @Column(name = "line_description", nullable = false, updatable = false)
    private String lineDescription;

    @Column(name = "hsn_sac_code", updatable = false)
    private String hsnSacCode;

    @Column(name = "gst_rate_percent", nullable = false, updatable = false)
    private int gstRatePercent;

    @Column(nullable = false, updatable = false)
    private boolean taxable;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected DispenseRecord() {
    }

    public DispenseRecord(UUID id, UUID tenantId, UUID dispenseId, UUID medicineId, int quantity,
                          long unitPricePaise, String lineDescription, String hsnSacCode, int gstRatePercent,
                          boolean taxable) {
        this.id = id;
        this.tenantId = tenantId;
        this.dispenseId = dispenseId;
        this.medicineId = medicineId;
        this.quantity = quantity;
        this.unitPricePaise = unitPricePaise;
        this.lineDescription = lineDescription;
        this.hsnSacCode = hsnSacCode;
        this.gstRatePercent = gstRatePercent;
        this.taxable = taxable;
    }

    public UUID getId() {
        return id;
    }

    public int getQuantity() {
        return quantity;
    }

    public long getUnitPricePaise() {
        return unitPricePaise;
    }

    public String getLineDescription() {
        return lineDescription;
    }

    public String getHsnSacCode() {
        return hsnSacCode;
    }

    public int getGstRatePercent() {
        return gstRatePercent;
    }

    public boolean isTaxable() {
        return taxable;
    }
}
