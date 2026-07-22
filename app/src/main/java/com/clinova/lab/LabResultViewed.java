package com.clinova.lab;

import com.clinova.shared.AuditableEvent;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * {@code lab.LabResultViewed} — a human viewed a patient's decrypted lab result (ADR-0026 §2, the audit-on-read
 * of ADR-0020 §5). Lab results are exactly the category audit-on-read was built for. Carries only ids in
 * {@code newState}, never the result value/flag itself — the read-audit records the access, not the data.
 */
public record LabResultViewed(
        UUID tenantId, UUID actorId, UUID orderId, UUID patientId,
        Instant occurredAt, Map<String, Object> newState) implements AuditableEvent {

    @Override
    public String action() {
        return "LAB_RESULT_VIEWED";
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
