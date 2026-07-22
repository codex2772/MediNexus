package com.clinova.lab;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Filter;

/**
 * An append-only ordered-test line within a {@link LabOrder} (ADR-0026 §4) — one billable test with pricing
 * and GST config <b>snapshotted at order time</b> (billing reads these, no re-lookup). Same append-only,
 * price-snapshot pattern as Pharmacy's {@code DispenseRecord}. This is catalog data (the test), not a result —
 * no clinical value lives here. Tenant-scoped: RLS + tenantFilter.
 */
@Entity
@Table(name = "lab_order_item")
@Filter(name = "tenantFilter", condition = "tenant_id = :tenantId")
public class LabOrderItem {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "order_id", nullable = false, updatable = false)
    private UUID orderId;

    @Column(name = "test_id", nullable = false, updatable = false)
    private UUID testId;

    @Column(name = "line_description", nullable = false, updatable = false)
    private String lineDescription;

    @Column(name = "unit_price_paise", nullable = false, updatable = false)
    private long unitPricePaise;

    @Column(name = "hsn_sac_code", updatable = false)
    private String hsnSacCode;

    @Column(name = "gst_rate_percent", nullable = false, updatable = false)
    private int gstRatePercent;

    @Column(nullable = false, updatable = false)
    private boolean taxable;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected LabOrderItem() {
    }

    public LabOrderItem(UUID id, UUID tenantId, UUID orderId, UUID testId, String lineDescription,
                        long unitPricePaise, String hsnSacCode, int gstRatePercent, boolean taxable) {
        this.id = id;
        this.tenantId = tenantId;
        this.orderId = orderId;
        this.testId = testId;
        this.lineDescription = lineDescription;
        this.unitPricePaise = unitPricePaise;
        this.hsnSacCode = hsnSacCode;
        this.gstRatePercent = gstRatePercent;
        this.taxable = taxable;
    }

    public UUID getId() {
        return id;
    }

    public UUID getTestId() {
        return testId;
    }

    public String getLineDescription() {
        return lineDescription;
    }

    public long getUnitPricePaise() {
        return unitPricePaise;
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
