package com.clinova.pharmacy;

import com.clinova.shared.AuditableEvent;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * {@code pharmacy.MedicineAdded} — a medicine entered the catalog. The name is catalog data (not patient
 * PII), so it may appear in the audit; there is no patient linkage here.
 */
public record MedicineAdded(
        UUID tenantId, UUID actorId, UUID medicineId, String name,
        Instant occurredAt, Map<String, Object> newState) implements AuditableEvent {

    @Override
    public String action() {
        return "MEDICINE_ADDED";
    }

    @Override
    public String entityType() {
        return "Medicine";
    }

    @Override
    public UUID entityId() {
        return medicineId;
    }
}
