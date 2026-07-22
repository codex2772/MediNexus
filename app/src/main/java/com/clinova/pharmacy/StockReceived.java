package com.clinova.pharmacy;

import com.clinova.shared.AuditableEvent;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** {@code pharmacy.StockReceived} — stock-in for a medicine at a facility (ADR-0025). Ids + quantity only. */
public record StockReceived(
        UUID tenantId, UUID actorId, UUID receiptId, UUID medicineId, UUID facilityId, int quantity,
        Instant occurredAt, Map<String, Object> newState) implements AuditableEvent {

    @Override
    public String action() {
        return "STOCK_RECEIVED";
    }

    @Override
    public String entityType() {
        return "StockReceipt";
    }

    @Override
    public UUID entityId() {
        return receiptId;
    }
}
