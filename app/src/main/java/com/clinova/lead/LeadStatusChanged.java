package com.clinova.lead;

import com.clinova.shared.AuditableEvent;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** {@code lead.LeadStatusChanged} — funnel status transition. Audited. */
public record LeadStatusChanged(
        UUID tenantId,
        UUID actorId,
        UUID leadId,
        String fromStatus,
        String toStatus,
        Instant occurredAt,
        Map<String, Object> newState) implements AuditableEvent {

    @Override
    public String action() {
        return "LEAD_STATUS_CHANGED";
    }

    @Override
    public String entityType() {
        return "Lead";
    }

    @Override
    public UUID entityId() {
        return leadId;
    }
}
