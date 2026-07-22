package com.clinova.lead;

import com.clinova.shared.AuditableEvent;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * {@code lead.LeadCaptured} — a new enquiry entered the funnel. Rides the proven audit rail. Carries NO
 * PII (ADR-0021): the contact name is not in the event (it lives encrypted on the lead row, ADR-0020), so
 * the serialized event in {@code event_publication} isn't a plaintext shadow copy.
 */
public record LeadCaptured(
        UUID tenantId,
        UUID actorId,
        UUID leadId,
        String source,
        Instant occurredAt,
        Map<String, Object> newState) implements AuditableEvent {

    @Override
    public String action() {
        return "LEAD_CAPTURED";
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
