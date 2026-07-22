package com.clinova.billing;

import com.clinova.shared.TenantContext;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Records a payment already collected (ADR-0016). Pure append — inserts a payment row and does NOT touch
 * the invoice, so concurrent recording never conflicts (unlike the version-guarded slot booking). Only
 * an ISSUED invoice is payable; that status is stable under payment inserts, so no read-then-write race.
 */
@Service
public class PaymentService {

    public record RecordPaymentCommand(UUID invoiceId, long amountPaise, PaymentMethod method, UUID facilityId) {
    }

    private final InvoiceRepository invoices;
    private final PaymentRepository payments;
    private final ApplicationEventPublisher events;

    public PaymentService(InvoiceRepository invoices, PaymentRepository payments, ApplicationEventPublisher events) {
        this.invoices = invoices;
        this.payments = payments;
        this.events = events;
    }

    @Transactional
    public UUID recordPayment(RecordPaymentCommand command) {
        UUID tenantId = TenantContext.getTenant();
        if (tenantId == null) {
            throw new IllegalStateException("No tenant bound to the current request");
        }
        UUID actor = TenantContext.getActor();

        Invoice invoice = invoices.findById(command.invoiceId())
                .orElseThrow(() -> new InvoiceNotFoundException(command.invoiceId()));
        if (!invoice.getFacilityId().equals(command.facilityId())) {
            throw new InvoiceFacilityMismatchException(command.invoiceId());
        }
        if (invoice.getStatus() != InvoiceStatus.ISSUED) {
            throw new InvoiceStateException(command.invoiceId(), "only an ISSUED invoice is payable");
        }
        if (command.amountPaise() <= 0) {
            throw new IllegalArgumentException("amount must be positive");
        }

        UUID id = UUID.randomUUID();
        payments.save(new Payment(id, tenantId, invoice.getId(), command.amountPaise(), command.method(), actor));
        events.publishEvent(new PaymentRecorded(tenantId, actor, invoice.getId(), id, command.amountPaise(),
                command.method().name(), Instant.now(),
                Map.of("amountPaise", command.amountPaise(), "method", command.method().name())));
        return id;
    }
}
