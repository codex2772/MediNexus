package com.clinova.billing;

import com.clinova.encounter.EncounterDirectory;
import com.clinova.encounter.EncounterSummary;
import com.clinova.patient.PatientDirectory;
import com.clinova.shared.TenantContext;
import com.clinova.tenant.FacilityDirectory;
import com.clinova.tenant.FacilitySupplier;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Invoice lifecycle + GST tax-invoice production (ADR-0016/0017). Auto-drafts from a completed encounter
 * (reading encounter + patient public APIs — one-way {@code billing → encounter}, {@code billing →
 * patient}), supports per-line tax config, and at ISSUE snapshots the supplier GST details (from
 * {@code tenant} via {@code FacilityDirectory}), computes CGST/SGST, and assigns a gap-free sequential
 * number. Money is integer paise. Paid-state is derived from payment rows.
 */
@Service
public class InvoiceService {

    public record AddLineItemCommand(UUID invoiceId, String description, long amountPaise, String hsnSacCode,
                                     TaxCategory taxCategory, int gstRatePercent, UUID facilityId) {
    }

    public record LineItemView(UUID id, String description, String hsnSacCode, String taxCategory,
                               int gstRatePercent, long taxableValuePaise, long cgstPaise, long sgstPaise) {
    }

    public record PaymentView(UUID id, long amountPaise, String method) {
    }

    public record InvoiceView(UUID id, String status, String invoiceNumber, Instant invoiceDate,
                              String financialYear, String supplierGstin, String supplierLegalName,
                              String supplierAddress, String placeOfSupply, String recipientName,
                              UUID patientId, UUID facilityId, UUID encounterId, String currency,
                              List<LineItemView> lineItems, long lineTotalPaise, long cgstTotalPaise,
                              long sgstTotalPaise, long totalPaise, long paidPaise, long balancePaise,
                              List<PaymentView> payments) {
    }

    private final InvoiceRepository invoices;
    private final InvoiceLineItemRepository lineItems;
    private final PaymentRepository payments;
    private final EncounterDirectory encounters;
    private final PatientDirectory patientDirectory;
    private final FacilityDirectory facilities;
    private final InvoiceNumberService invoiceNumbers;
    private final com.clinova.ipd.IpdDirectory ipd;
    private final com.clinova.pharmacy.PharmacyDirectory pharmacy;
    private final com.clinova.lab.LabDirectory lab;
    private final TariffService tariffs;
    private final InpatientChargeCalculator inpatientCharges;
    private final ApplicationEventPublisher events;
    private final long consultationFeePaise;
    private final String consultationSacCode;

    public InvoiceService(InvoiceRepository invoices, InvoiceLineItemRepository lineItems, PaymentRepository payments,
                          EncounterDirectory encounters, PatientDirectory patientDirectory,
                          FacilityDirectory facilities, InvoiceNumberService invoiceNumbers,
                          com.clinova.ipd.IpdDirectory ipd, com.clinova.pharmacy.PharmacyDirectory pharmacy,
                          com.clinova.lab.LabDirectory lab,
                          TariffService tariffs, InpatientChargeCalculator inpatientCharges,
                          ApplicationEventPublisher events,
                          @Value("${clinova.billing.consultation-fee-paise}") long consultationFeePaise,
                          @Value("${clinova.billing.consultation-sac-code:}") String consultationSacCode) {
        this.invoices = invoices;
        this.lineItems = lineItems;
        this.payments = payments;
        this.encounters = encounters;
        this.patientDirectory = patientDirectory;
        this.facilities = facilities;
        this.invoiceNumbers = invoiceNumbers;
        this.ipd = ipd;
        this.pharmacy = pharmacy;
        this.lab = lab;
        this.tariffs = tariffs;
        this.inpatientCharges = inpatientCharges;
        this.events = events;
        this.consultationFeePaise = consultationFeePaise;
        this.consultationSacCode = consultationSacCode == null || consultationSacCode.isBlank() ? null : consultationSacCode;
    }

    @Transactional
    public void createDraftFromEncounter(UUID encounterId) {
        UUID tenantId = requireTenant();
        UUID actor = TenantContext.getActor();
        if (invoices.existsByEncounterId(encounterId)) {
            return; // at-least-once safe
        }
        EncounterSummary encounter = encounters.findSummary(encounterId)
                .orElseThrow(() -> new IllegalStateException("Encounter not found for invoicing: " + encounterId));
        String recipientName = patientDirectory.findPatientName(encounter.patientId()).orElse(null);

        UUID invoiceId = UUID.randomUUID();
        invoices.save(Invoice.draft(invoiceId, tenantId, encounter.patientId(), encounter.facilityId(), encounterId,
                "INR", recipientName));

        // The line describes the SERVICE, not the diagnosis (ADR-0021): embedding the diagnosis here copied
        // encrypted PHI (ADR-0020) into an unencrypted column. If diagnosis-on-invoice is ever needed (e.g.
        // insurance claims), render it from the encrypted source, don't persist it into the description.
        // Healthcare consultation is broadly GST-EXEMPT — but categorisation needs CA review (ADR-0017).
        lineItems.save(new InvoiceLineItem(UUID.randomUUID(), tenantId, invoiceId, "Consultation",
                consultationFeePaise, consultationSacCode, TaxCategory.EXEMPT, 0));

        events.publishEvent(new InvoiceCreated(tenantId, actor, invoiceId, encounter.patientId(), encounterId,
                consultationFeePaise, Instant.now(),
                Map.of("encounterId", encounterId.toString(), "status", "DRAFT", "totalPaise", consultationFeePaise)));
    }

    /**
     * Auto-draft an inpatient invoice from a discharged admission (ADR-0024): one bed-day line per stay
     * segment, priced at that ward type's tariff. TAXABLE lines (the first real exercise of the GST split).
     * Idempotent: the fast-path existence check plus the {@code unique(admission_id)} index — a duplicate's
     * {@code DataIntegrityViolationException} is deliberately left to propagate (the caller swallows it), so
     * a retried/redelivered discharge yields exactly one invoice.
     */
    @Transactional
    public void createDraftFromAdmission(UUID admissionId) {
        UUID tenantId = requireTenant();
        UUID actor = TenantContext.getActor();
        if (invoices.existsByAdmissionId(admissionId)) {
            return; // at-least-once safe (fast path)
        }
        var stay = ipd.findStay(admissionId)
                .orElseThrow(() -> new IllegalStateException("Admission not found for invoicing: " + admissionId));
        String recipientName = patientDirectory.findPatientName(stay.patientId()).orElse(null);
        List<InpatientChargeCalculator.LineSpec> specs = inpatientCharges.compute(stay.segments(),
                wardType -> tariffs.rateFor(stay.facilityId(), wardType));

        UUID invoiceId = UUID.randomUUID();
        // Flush the invoice insert now so the unique(admission_id) violation surfaces HERE and propagates
        // out of this transaction (the listener catches it) — not caught-and-committed (UnexpectedRollback).
        invoices.saveAndFlush(Invoice.draftForAdmission(invoiceId, tenantId, stay.patientId(), stay.facilityId(),
                admissionId, "INR", recipientName));

        long total = 0;
        for (InpatientChargeCalculator.LineSpec spec : specs) {
            lineItems.save(new InvoiceLineItem(UUID.randomUUID(), tenantId, invoiceId, spec.description(),
                    spec.amountPaise(), spec.hsnSacCode(), spec.taxCategory(), spec.gstRatePercent()));
            total += spec.amountPaise();
        }

        events.publishEvent(new InvoiceCreated(tenantId, actor, invoiceId, stay.patientId(), null, total,
                Instant.now(), Map.of("admissionId", admissionId.toString(), "status", "DRAFT", "totalPaise", total)));
    }

    /**
     * Auto-draft a pharmacy invoice from a dispense (ADR-0025 §4): one TAXABLE line per dispensed medicine,
     * priced at the quantity × the unit price snapshotted at dispense (billing does NOT re-look-up pharmacy
     * prices). Pharmacy's directory carries a dependency-neutral {@code taxable} boolean + rate + HSN; billing
     * owns the mapping to its {@link TaxCategory} here (so pharmacy never imports a billing type — one-way
     * {@code billing → pharmacy}). Idempotent exactly like the admission path: fast-path check plus the
     * {@code unique(dispense_id)} index, whose {@code DataIntegrityViolationException} propagates to the
     * listener (never caught-and-committed).
     */
    @Transactional
    public void createDraftFromDispense(UUID dispenseId) {
        UUID tenantId = requireTenant();
        UUID actor = TenantContext.getActor();
        if (invoices.existsByDispenseId(dispenseId)) {
            return; // at-least-once safe (fast path)
        }
        var dispensed = pharmacy.findDispense(dispenseId)
                .orElseThrow(() -> new IllegalStateException("Dispense not found for invoicing: " + dispenseId));
        String recipientName = patientDirectory.findPatientName(dispensed.patientId()).orElse(null);

        UUID invoiceId = UUID.randomUUID();
        // Flush now so a unique(dispense_id) violation surfaces HERE and propagates out (the listener catches
        // it) — not caught-and-committed inside this tx (which would UnexpectedRollback).
        invoices.saveAndFlush(Invoice.draftForDispense(invoiceId, tenantId, dispensed.patientId(),
                dispensed.facilityId(), dispenseId, "INR", recipientName));

        long total = 0;
        for (var line : dispensed.lines()) {
            long amount = (long) line.quantity() * line.unitPricePaise();
            TaxCategory category = line.taxable() ? TaxCategory.TAXABLE : TaxCategory.EXEMPT;
            int rate = line.taxable() ? line.gstRatePercent() : 0;
            lineItems.save(new InvoiceLineItem(UUID.randomUUID(), tenantId, invoiceId, line.description(),
                    amount, line.hsnSacCode(), category, rate));
            total += amount;
        }

        events.publishEvent(new InvoiceCreated(tenantId, actor, invoiceId, dispensed.patientId(), null, total,
                Instant.now(), Map.of("dispenseId", dispenseId.toString(), "status", "DRAFT", "totalPaise", total)));
    }

    /**
     * Auto-draft a lab invoice from an order (ADR-0026 §4): one line per ordered test, priced at the snapshot
     * taken at order time (billing does NOT re-look-up lab prices). Diagnostic services are <b>EXEMPT by
     * default</b> (ADR-0026 §5) — the first auto-draft path whose lines are typically EXEMPT. Same
     * dependency-neutral {@code taxable} boolean from {@code LabDirectory}; billing owns the {@link TaxCategory}
     * mapping (one-way {@code billing → lab}). Idempotent: fast-path check + {@code unique(lab_order_id)}, whose
     * violation propagates to the listener (never caught-and-committed).
     */
    @Transactional
    public void createDraftFromLabOrder(UUID labOrderId) {
        UUID tenantId = requireTenant();
        UUID actor = TenantContext.getActor();
        if (invoices.existsByLabOrderId(labOrderId)) {
            return; // at-least-once safe (fast path)
        }
        var ordered = lab.findOrder(labOrderId)
                .orElseThrow(() -> new IllegalStateException("Lab order not found for invoicing: " + labOrderId));
        String recipientName = patientDirectory.findPatientName(ordered.patientId()).orElse(null);

        UUID invoiceId = UUID.randomUUID();
        // Flush now so a unique(lab_order_id) violation surfaces HERE and propagates out (the listener catches
        // it) — not caught-and-committed inside this tx (which would UnexpectedRollback).
        invoices.saveAndFlush(Invoice.draftForLabOrder(invoiceId, tenantId, ordered.patientId(),
                ordered.facilityId(), labOrderId, "INR", recipientName));

        long total = 0;
        for (var line : ordered.lines()) {
            TaxCategory category = line.taxable() ? TaxCategory.TAXABLE : TaxCategory.EXEMPT;
            int rate = line.taxable() ? line.gstRatePercent() : 0;
            lineItems.save(new InvoiceLineItem(UUID.randomUUID(), tenantId, invoiceId, line.description(),
                    line.unitPricePaise(), line.hsnSacCode(), category, rate));
            total += line.unitPricePaise();
        }

        events.publishEvent(new InvoiceCreated(tenantId, actor, invoiceId, ordered.patientId(), null, total,
                Instant.now(), Map.of("labOrderId", labOrderId.toString(), "status", "DRAFT", "totalPaise", total)));
    }

    @Transactional
    public UUID addLineItem(AddLineItemCommand command) {
        UUID tenantId = requireTenant();
        UUID actor = TenantContext.getActor();
        Invoice invoice = load(command.invoiceId());
        requireFacility(invoice, command.facilityId());
        invoice.assertDraft();
        if (command.amountPaise() <= 0) {
            throw new IllegalArgumentException("amount must be positive");
        }
        TaxCategory category = command.taxCategory() != null ? command.taxCategory() : TaxCategory.TAXABLE;
        int rate = category == TaxCategory.TAXABLE ? command.gstRatePercent() : 0;
        UUID id = UUID.randomUUID();
        lineItems.save(new InvoiceLineItem(id, tenantId, invoice.getId(), command.description(),
                command.amountPaise(), command.hsnSacCode(), category, rate));
        events.publishEvent(new InvoiceLineItemAdded(tenantId, actor, invoice.getId(), id, command.amountPaise(),
                Instant.now(), Map.of("description", command.description(), "amountPaise", command.amountPaise(),
                        "taxCategory", category.name(), "gstRatePercent", rate,
                        "hsnSacCode", String.valueOf(command.hsnSacCode()))));
        return id;
    }

    @Transactional
    public String issue(UUID invoiceId, UUID facilityId) {
        UUID tenantId = requireTenant();
        UUID actor = TenantContext.getActor();
        Invoice invoice = load(invoiceId);            // Hibernate op first: binds tenant GUC on the connection
        requireFacility(invoice, facilityId);
        invoice.assertDraft();

        FacilitySupplier supplier = facilities.findSupplier(invoice.getFacilityId())
                .orElseThrow(() -> new InvoiceStateException(invoiceId,
                        "facility is not GST-registered; cannot issue a legal tax invoice"));

        List<InvoiceLineItem> lines = lineItems.findByInvoiceId(invoiceId);
        long cgst = lines.stream().mapToLong(InvoiceLineItem::cgstPaise).sum();
        long sgst = lines.stream().mapToLong(InvoiceLineItem::sgstPaise).sum();

        Instant now = Instant.now();
        String fy = FinancialYears.of(now);
        long seq = invoiceNumbers.nextNumber(tenantId, supplier.gstin(), fy); // gap-free, atomic with this tx
        String number = "INV/" + FinancialYears.shortForm(fy) + "/" + String.format("%05d", seq);

        invoice.issue(number, seq, now, fy, supplier.gstin(), supplier.legalName(), supplier.addressLine(),
                supplier.stateCode(), cgst, sgst);
        saveGuarded(invoice);

        events.publishEvent(new InvoiceIssued(tenantId, actor, invoice.getId(), number, now,
                Map.of("invoiceNumber", number, "cgstPaise", cgst, "sgstPaise", sgst,
                        "placeOfSupply", String.valueOf(supplier.stateCode()))));
        return number;
    }

    @Transactional
    public void cancel(UUID invoiceId, UUID facilityId) {
        UUID tenantId = requireTenant();
        UUID actor = TenantContext.getActor();
        Invoice invoice = load(invoiceId);
        requireFacility(invoice, facilityId);
        invoice.cancel();
        saveGuarded(invoice);
        events.publishEvent(new InvoiceCancelled(tenantId, actor, invoice.getId(), Instant.now(),
                Map.of("status", "CANCELLED")));
    }

    @Transactional(readOnly = true)
    public InvoiceView getView(UUID invoiceId, UUID facilityId) {
        Invoice invoice = load(invoiceId);
        requireFacility(invoice, facilityId);
        List<InvoiceLineItem> lines = lineItems.findByInvoiceId(invoiceId);
        List<Payment> pays = payments.findByInvoiceId(invoiceId);

        long lineTotal = lines.stream().mapToLong(InvoiceLineItem::getAmountPaise).sum();
        long cgstTotal = lines.stream().mapToLong(InvoiceLineItem::cgstPaise).sum();
        long sgstTotal = lines.stream().mapToLong(InvoiceLineItem::sgstPaise).sum();
        long total = lineTotal + cgstTotal + sgstTotal;
        long paid = pays.stream().mapToLong(Payment::getAmountPaise).sum();

        return new InvoiceView(invoice.getId(), effectiveStatus(invoice.getStatus(), total, paid),
                invoice.getInvoiceNumber(), invoice.getInvoiceDate(), invoice.getFinancialYear(),
                invoice.getSupplierGstin(), invoice.getSupplierLegalName(), invoice.getSupplierAddress(),
                invoice.getPlaceOfSupply(), invoice.getRecipientName(),
                invoice.getPatientId(), invoice.getFacilityId(), invoice.getEncounterId(), invoice.getCurrency(),
                lines.stream().map(l -> new LineItemView(l.getId(), l.getDescription(), l.getHsnSacCode(),
                        l.getTaxCategory().name(), l.getGstRatePercent(), l.getAmountPaise(),
                        l.cgstPaise(), l.sgstPaise())).toList(),
                lineTotal, cgstTotal, sgstTotal, total, paid, total - paid,
                pays.stream().map(p -> new PaymentView(p.getId(), p.getAmountPaise(), p.getMethod().name())).toList());
    }

    /** Paid-state is DERIVED (ADR-0016), never stored. */
    static String effectiveStatus(InvoiceStatus stored, long total, long paid) {
        return switch (stored) {
            case DRAFT -> "DRAFT";
            case CANCELLED -> "CANCELLED";
            case ISSUED -> paid <= 0 ? "ISSUED" : (paid < total ? "PARTIALLY_PAID" : "PAID");
        };
    }

    private Invoice load(UUID invoiceId) {
        return invoices.findById(invoiceId).orElseThrow(() -> new InvoiceNotFoundException(invoiceId));
    }

    private void requireFacility(Invoice invoice, UUID requestFacility) {
        if (!invoice.getFacilityId().equals(requestFacility)) {
            throw new InvoiceFacilityMismatchException(invoice.getId());
        }
    }

    private void saveGuarded(Invoice invoice) {
        try {
            invoices.saveAndFlush(invoice);
        } catch (OptimisticLockingFailureException e) {
            throw new InvoiceStateException(invoice.getId(), "concurrent modification");
        }
    }

    private static UUID requireTenant() {
        UUID tenantId = TenantContext.getTenant();
        if (tenantId == null) {
            throw new IllegalStateException("No tenant bound to the current request");
        }
        return tenantId;
    }
}
