package com.clinova.lead;

import com.clinova.shared.AuditableEvent;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * {@code lead.LeadConverted} — the lead became (or linked to) a Patient. {@code createdNewPatient}
 * distinguishes a fresh registration from a dedupe-link to an existing patient (ADR-0015).
 */
public record LeadConverted(
        UUID tenantId,
        UUID actorId,
        UUID leadId,
        UUID patientId,
        boolean createdNewPatient,
        Instant occurredAt,
        Map<String, Object> newState) implements AuditableEvent {

    @Override
    public String action() {
        return "LEAD_CONVERTED";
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
