package com.clinova.lab;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Filter;

/**
 * An orderable lab test in the catalog (ADR-0026 §2) — tenant-scoped product data, NOT patient PII (a shared
 * catalog, like {@code Medicine}). Carries pricing and GST config. Diagnostic services are <b>EXEMPT by
 * default</b> (ADR-0026 §5 — the contrast with TAXABLE medicines); rate/HSN/category are CA-review
 * placeholders folded into blocker A1. Tenant-scoped: RLS + tenantFilter.
 */
@Entity
@Table(name = "lab_test")
@Filter(name = "tenantFilter", condition = "tenant_id = :tenantId")
public class LabTest {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(nullable = false)
    private String name;

    @Column(name = "specimen_type")
    private String specimenType;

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

    protected LabTest() {
    }

    public LabTest(UUID id, UUID tenantId, String name, String specimenType, String hsnSacCode,
                   int gstRatePercent, boolean taxable, long unitPricePaise) {
        this.id = id;
        this.tenantId = tenantId;
        this.name = name;
        this.specimenType = specimenType;
        this.hsnSacCode = hsnSacCode;
        this.gstRatePercent = gstRatePercent;
        this.taxable = taxable;
        this.unitPricePaise = unitPricePaise;
    }

    /** Billable line description — catalog data (test name), not patient data. */
    public String describe() {
        return name;
    }

    public UUID getId() {
        return id;
    }

    public String getName() {
        return name;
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
