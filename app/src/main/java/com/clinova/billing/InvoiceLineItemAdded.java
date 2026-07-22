package com.clinova.billing;

import com.clinova.shared.AuditableEvent;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** {@code billing.InvoiceLineItemAdded} — a manual charge line was added to a DRAFT invoice. Audited. */
public record InvoiceLineItemAdded(
        UUID tenantId,
        UUID actorId,
        UUID invoiceId,
        UUID lineItemId,
        long amountPaise,
        Instant occurredAt,
        Map<String, Object> newState) implements AuditableEvent {

    @Override
    public String action() {
        return "INVOICE_LINE_ITEM_ADDED";
    }

    @Override
    public String entityType() {
        return "Invoice";
    }

    @Override
    public UUID entityId() {
        return invoiceId;
    }
}
