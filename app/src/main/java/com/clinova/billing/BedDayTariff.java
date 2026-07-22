package com.clinova.billing;

import com.clinova.ipd.WardType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Filter;

/**
 * The bed-day rate for a {@code (facility, ward-type)} (ADR-0024 §2) — rates as data, not hardcoded.
 * GENERAL/ICU/PRIVATE (ADR-0023) differ. Tenant/facility-scoped: RLS + {@code tenantFilter}.
 *
 * <p>Bed charges are TAXABLE for GST, but the actual rate/HSN/category (incl. room-category exemption
 * thresholds) is a <b>CA-review placeholder</b> (ADR-0017 posture) — configurable here precisely so a CA
 * can set the reviewed values without a code change.
 */
@Entity
@Table(name = "bed_day_tariff")
@Filter(name = "tenantFilter", condition = "tenant_id = :tenantId")
public class BedDayTariff {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "facility_id", nullable = false, updatable = false)
    private UUID facilityId;

    @Enumerated(EnumType.STRING)
    @Column(name = "ward_type", nullable = false, updatable = false)
    private WardType wardType;

    @Column(name = "rate_paise", nullable = false)
    private long ratePaise;

    @Column(name = "hsn_sac_code")
    private String hsnSacCode;

    @Enumerated(EnumType.STRING)
    @Column(name = "tax_category", nullable = false)
    private TaxCategory taxCategory;

    @Column(name = "gst_rate_percent", nullable = false)
    private int gstRatePercent;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected BedDayTariff() {
    }

    public BedDayTariff(UUID id, UUID tenantId, UUID facilityId, WardType wardType, long ratePaise,
                        String hsnSacCode, TaxCategory taxCategory, int gstRatePercent) {
        this.id = id;
        this.tenantId = tenantId;
        this.facilityId = facilityId;
        this.wardType = wardType;
        this.ratePaise = ratePaise;
        this.hsnSacCode = hsnSacCode;
        this.taxCategory = taxCategory;
        this.gstRatePercent = gstRatePercent;
    }

    public void update(long ratePaise, String hsnSacCode, TaxCategory taxCategory, int gstRatePercent) {
        this.ratePaise = ratePaise;
        this.hsnSacCode = hsnSacCode;
        this.taxCategory = taxCategory;
        this.gstRatePercent = gstRatePercent;
    }

    public UUID getId() {
        return id;
    }

    public long getRatePaise() {
        return ratePaise;
    }

    public String getHsnSacCode() {
        return hsnSacCode;
    }

    public TaxCategory getTaxCategory() {
        return taxCategory;
    }

    public int getGstRatePercent() {
        return gstRatePercent;
    }
}
