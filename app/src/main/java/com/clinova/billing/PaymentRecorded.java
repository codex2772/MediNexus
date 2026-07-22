package com.clinova.billing;

import com.clinova.shared.AuditableEvent;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** {@code billing.PaymentRecorded} — a collected payment was recorded against an invoice. Audited. */
public record PaymentRecorded(
        UUID tenantId,
        UUID actorId,
        UUID invoiceId,
        UUID paymentId,
        long amountPaise,
        String method,
        Instant occurredAt,
        Map<String, Object> newState) implements AuditableEvent {

    @Override
    public String action() {
        return "PAYMENT_RECORDED";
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
