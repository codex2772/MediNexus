package com.clinova.billing;

import com.clinova.crypto.EncryptedStringConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.UpdateTimestamp;

/**
 * Invoice aggregate (ADR-0016/0017). Stored status is the human lifecycle {DRAFT, ISSUED, CANCELLED};
 * the paid-state is derived from payment rows. At ISSUE the legal tax-invoice snapshot is fixed: the
 * gap-free sequential number, invoice date, supplier GST details, place of supply, and CGST/SGST — none
 * of which exist for a DRAFT. {@code @Version} guards concurrent lifecycle transitions. Tenant-scoped.
 */
@Entity
@Table(name = "invoice")
@Filter(name = "tenantFilter", condition = "tenant_id = :tenantId")
public class Invoice {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "patient_id", nullable = false, updatable = false)
    private UUID patientId;

    @Column(name = "facility_id", nullable = false, updatable = false)
    private UUID facilityId;

    @Column(name = "encounter_id", updatable = false)
    private UUID encounterId;

    // An invoice originates from an encounter (OPD), an admission (IPD, ADR-0024), a pharmacy dispense
    // (ADR-0025), OR a lab order (ADR-0026) — exactly one source.
    @Column(name = "admission_id", updatable = false)
    private UUID admissionId;

    @Column(name = "dispense_id", updatable = false)
    private UUID dispenseId;

    @Column(name = "lab_order_id", updatable = false)
    private UUID labOrderId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private InvoiceStatus status;

    @Column(nullable = false)
    private String currency;

    // Patient name snapshot — PII, encrypted at rest (ADR-0020 §3). Supplier GSTIN/name/address are the
    // clinic's own public tax identity, deliberately NOT encrypted.
    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "recipient_name")
    private String recipientName;

    // --- tax-invoice snapshot, assigned only at ISSUE (ADR-0017) ---
    @Column(name = "invoice_number")
    private String invoiceNumber;

    @Column(name = "invoice_seq")
    private Long invoiceSeq;

    @Column(name = "invoice_date")
    private Instant invoiceDate;

    @Column(name = "financial_year")
    private String financialYear;

    @Column(name = "supplier_gstin")
    private String supplierGstin;

    @Column(name = "supplier_legal_name")
    private String supplierLegalName;

    @Column(name = "supplier_address")
    private String supplierAddress;

    @Column(name = "place_of_supply")
    private String placeOfSupply;

    @Column(name = "cgst_paise", nullable = false)
    private long cgstPaise;

    @Column(name = "sgst_paise", nullable = false)
    private long sgstPaise;

    @Version
    @Column(nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Invoice() {
    }

    public static Invoice draft(UUID id, UUID tenantId, UUID patientId, UUID facilityId, UUID encounterId,
                                String currency, String recipientName) {
        Invoice invoice = new Invoice();
        invoice.id = id;
        invoice.tenantId = tenantId;
        invoice.patientId = patientId;
        invoice.facilityId = facilityId;
        invoice.encounterId = encounterId;
        invoice.currency = currency;
        invoice.recipientName = recipientName;
        invoice.status = InvoiceStatus.DRAFT;
        return invoice;
    }

    /** An inpatient DRAFT invoice keyed by admission (ADR-0024). Same aggregate, bed-day lines added by the caller. */
    public static Invoice draftForAdmission(UUID id, UUID tenantId, UUID patientId, UUID facilityId,
                                            UUID admissionId, String currency, String recipientName) {
        Invoice invoice = draft(id, tenantId, patientId, facilityId, null, currency, recipientName);
        invoice.admissionId = admissionId;
        return invoice;
    }

    /** A pharmacy DRAFT invoice keyed by dispense (ADR-0025). Same aggregate, TAXABLE medicine lines added by the caller. */
    public static Invoice draftForDispense(UUID id, UUID tenantId, UUID patientId, UUID facilityId,
                                           UUID dispenseId, String currency, String recipientName) {
        Invoice invoice = draft(id, tenantId, patientId, facilityId, null, currency, recipientName);
        invoice.dispenseId = dispenseId;
        return invoice;
    }

    /** A lab DRAFT invoice keyed by lab order (ADR-0026). Same aggregate, ordered-test lines (EXEMPT by default). */
    public static Invoice draftForLabOrder(UUID id, UUID tenantId, UUID patientId, UUID facilityId,
                                           UUID labOrderId, String currency, String recipientName) {
        Invoice invoice = draft(id, tenantId, patientId, facilityId, null, currency, recipientName);
        invoice.labOrderId = labOrderId;
        return invoice;
    }

    public void assertDraft() {
        if (status != InvoiceStatus.DRAFT) {
            throw new InvoiceStateException(id, "invoice is not DRAFT");
        }
    }

    /**
     * DRAFT -> ISSUED with the legal tax-invoice snapshot (ADR-0017). The human checkpoint that makes the
     * invoice payable and produces a legal tax invoice.
     */
    public void issue(String invoiceNumber, long invoiceSeq, Instant invoiceDate, String financialYear,
                      String supplierGstin, String supplierLegalName, String supplierAddress,
                      String placeOfSupply, long cgstPaise, long sgstPaise) {
        if (status != InvoiceStatus.DRAFT) {
            throw new InvoiceStateException(id, "only a DRAFT invoice can be issued");
        }
        this.status = InvoiceStatus.ISSUED;
        this.invoiceNumber = invoiceNumber;
        this.invoiceSeq = invoiceSeq;
        this.invoiceDate = invoiceDate;
        this.financialYear = financialYear;
        this.supplierGstin = supplierGstin;
        this.supplierLegalName = supplierLegalName;
        this.supplierAddress = supplierAddress;
        this.placeOfSupply = placeOfSupply;
        this.cgstPaise = cgstPaise;
        this.sgstPaise = sgstPaise;
    }

    public void cancel() {
        if (status == InvoiceStatus.CANCELLED) {
            throw new InvoiceStateException(id, "invoice already cancelled");
        }
        status = InvoiceStatus.CANCELLED;
    }

    public UUID getId() {
        return id;
    }

    public UUID getPatientId() {
        return patientId;
    }

    public UUID getFacilityId() {
        return facilityId;
    }

    public UUID getEncounterId() {
        return encounterId;
    }

    public UUID getDispenseId() {
        return dispenseId;
    }

    public UUID getLabOrderId() {
        return labOrderId;
    }

    public InvoiceStatus getStatus() {
        return status;
    }

    public String getCurrency() {
        return currency;
    }

    public String getRecipientName() {
        return recipientName;
    }

    public String getInvoiceNumber() {
        return invoiceNumber;
    }

    public Long getInvoiceSeq() {
        return invoiceSeq;
    }

    public Instant getInvoiceDate() {
        return invoiceDate;
    }

    public String getFinancialYear() {
        return financialYear;
    }

    public String getSupplierGstin() {
        return supplierGstin;
    }

    public String getSupplierLegalName() {
        return supplierLegalName;
    }

    public String getSupplierAddress() {
        return supplierAddress;
    }

    public String getPlaceOfSupply() {
        return placeOfSupply;
    }

    public long getCgstPaise() {
        return cgstPaise;
    }

    public long getSgstPaise() {
        return sgstPaise;
    }
}
