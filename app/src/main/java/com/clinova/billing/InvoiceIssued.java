package com.clinova.billing;

import com.clinova.shared.AuditableEvent;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * {@code billing.InvoiceIssued} — the human checkpoint: DRAFT -> ISSUED (now payable), carrying the
 * assigned legal sequential invoice number (ADR-0017). Audited.
 */
public record InvoiceIssued(
        UUID tenantId,
        UUID actorId,
        UUID invoiceId,
        String invoiceNumber,
        Instant occurredAt,
        Map<String, Object> newState) implements AuditableEvent {

    @Override
    public String action() {
        return "INVOICE_ISSUED";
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
