package com.clinova.billing;

import com.clinova.shared.AuditableEvent;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** {@code billing.InvoiceCancelled} — invoice voided. Audited. (Refunds are deferred.) */
public record InvoiceCancelled(
        UUID tenantId,
        UUID actorId,
        UUID invoiceId,
        Instant occurredAt,
        Map<String, Object> newState) implements AuditableEvent {

    @Override
    public String action() {
        return "INVOICE_CANCELLED";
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
