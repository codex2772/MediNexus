package com.clinova.lab;

import com.clinova.shared.AuditableEvent;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * {@code lab.LabOrdered} — a lab order was raised and is now billable (ADR-0026 §4). Billing consumes this and
 * reads the ordered tests via {@code LabDirectory}. Carries only ids + a test count (ADR-0021): no clinical
 * content — a lab order references, but does not copy, the encounter.
 */
public record LabOrdered(
        UUID tenantId, UUID actorId, UUID orderId, UUID patientId, UUID facilityId, UUID encounterId,
        int testCount, Instant occurredAt, Map<String, Object> newState) implements AuditableEvent {

    @Override
    public String action() {
        return "LAB_ORDERED";
    }

    @Override
    public String entityType() {
        return "LabOrder";
    }

    @Override
    public UUID entityId() {
        return orderId;
    }
}
