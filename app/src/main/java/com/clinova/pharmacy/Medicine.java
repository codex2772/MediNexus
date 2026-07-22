package com.clinova.pharmacy;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Filter;

/**
 * A medicine catalog item (ADR-0025) — tenant-scoped product data, NOT patient PII (a shared catalog, like
 * a SKU). Carries pricing and GST config. Medicines are TAXABLE by default; the rate/HSN/category are
 * <b>CA-review placeholders</b> (ADR-0017 posture, folded into blocker A1). Tenant-scoped: RLS + tenantFilter.
 */
@Entity
@Table(name = "medicine")
@Filter(name = "tenantFilter", condition = "tenant_id = :tenantId")
public class Medicine {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(nullable = false)
    private String name;

    @Column
    private String form;

    @Column
    private String strength;

    @Column(name = "hsn_sac_code")
    private String hsnSacCode;

    @Column(name = "gst_rate_percent", nullable = false)
    private int gstRatePercent;

    @Column(nullable = false)
    private boolean taxable;

    @Column(name = "unit_price_paise", nullable = false)
    private long unitPricePaise;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected Medicine() {
    }

    public Medicine(UUID id, UUID tenantId, String name, String form, String strength, String hsnSacCode,
                    int gstRatePercent, boolean taxable, long unitPricePaise) {
        this.id = id;
        this.tenantId = tenantId;
        this.name = name;
        this.form = form;
        this.strength = strength;
        this.hsnSacCode = hsnSacCode;
        this.gstRatePercent = gstRatePercent;
        this.taxable = taxable;
        this.unitPricePaise = unitPricePaise;
    }

    /** Snapshot description for a dispensed line — catalog data (name/strength/form), not patient PII. */
    public String describe() {
        StringBuilder sb = new StringBuilder(name);
        if (strength != null && !strength.isBlank()) {
            sb.append(' ').append(strength);
        }
        if (form != null && !form.isBlank()) {
            sb.append(' ').append(form);
        }
        return sb.toString();
    }

    public UUID getId() {
        return id;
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

    public long getUnitPricePaise() {
        return unitPricePaise;
    }
}
