package com.clinova.billing;

import com.clinova.shared.AuditableEvent;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** {@code billing.InvoiceCreated} — a DRAFT invoice was auto-created from a completed encounter. Audited. */
public record InvoiceCreated(
        UUID tenantId,
        UUID actorId,
        UUID invoiceId,
        UUID patientId,
        UUID encounterId,
        long totalPaise,
        Instant occurredAt,
        Map<String, Object> newState) implements AuditableEvent {

    @Override
    public String action() {
        return "INVOICE_CREATED";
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
