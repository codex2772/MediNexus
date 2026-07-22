package com.clinova.billing;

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
 * A charge line on an invoice, with per-line GST configuration (ADR-0017): HSN/SAC, tax category, GST
 * rate. Money is integer paise. Tenant-scoped.
 */
@Entity
@Table(name = "invoice_line_item")
@Filter(name = "tenantFilter", condition = "tenant_id = :tenantId")
public class InvoiceLineItem {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "invoice_id", nullable = false, updatable = false)
    private UUID invoiceId;

    @Column(nullable = false)
    private String description;

    @Column(name = "amount_paise", nullable = false)
    private long amountPaise;

    @Column(name = "hsn_sac_code")
    private String hsnSacCode;

    @Enumerated(EnumType.STRING)
    @Column(name = "tax_category", nullable = false)
    private TaxCategory taxCategory;

    @Column(name = "gst_rate_percent", nullable = false)
    private int gstRatePercent;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected InvoiceLineItem() {
    }

    public InvoiceLineItem(UUID id, UUID tenantId, UUID invoiceId, String description, long amountPaise,
                           String hsnSacCode, TaxCategory taxCategory, int gstRatePercent) {
        this.id = id;
        this.tenantId = tenantId;
        this.invoiceId = invoiceId;
        this.description = description;
        this.amountPaise = amountPaise;
        this.hsnSacCode = hsnSacCode;
        this.taxCategory = taxCategory;
        this.gstRatePercent = gstRatePercent;
    }

    /** GST on this line (0 for EXEMPT). Intra-state: split CGST = gst/2, SGST = gst − CGST (no paise lost). */
    public long gstPaise() {
        return taxCategory == TaxCategory.TAXABLE ? (amountPaise * gstRatePercent) / 100 : 0;
    }

    public long cgstPaise() {
        return gstPaise() / 2;
    }

    public long sgstPaise() {
        return gstPaise() - cgstPaise();
    }

    public UUID getId() {
        return id;
    }

    public String getDescription() {
        return description;
    }

    public long getAmountPaise() {
        return amountPaise;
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
