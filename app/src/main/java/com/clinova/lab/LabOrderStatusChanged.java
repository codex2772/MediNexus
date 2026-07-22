package com.clinova.lab;

import com.clinova.shared.AuditableEvent;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * {@code lab.LabOrderStatusChanged} — a lab order transitioned (COLLECTED / RESULTED / REPORTED / CANCELLED),
 * or a result was appended/amended. The {@code action} distinguishes which (e.g. {@code LAB_SAMPLE_COLLECTED},
 * {@code LAB_RESULTS_ENTERED}, {@code LAB_ORDER_REPORTED}, {@code LAB_ORDER_CANCELLED}, {@code
 * LAB_RESULT_AMENDED}). Ids + status only (ADR-0021) — <b>never</b> the result value or abnormal flag.
 */
public record LabOrderStatusChanged(
        UUID tenantId, UUID actorId, UUID orderId, String action,
        Instant occurredAt, Map<String, Object> newState) implements AuditableEvent {

    @Override
    public String action() {
        return action;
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
