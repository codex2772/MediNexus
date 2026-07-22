package com.clinova.scheduling;

import com.clinova.shared.AuditableEvent;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** {@code scheduling.ProviderRegistered} — closes the audit gap flagged last session; rides the proven rail. */
public record ProviderRegistered(
        UUID tenantId,
        UUID actorId,
        UUID providerId,
        UUID providerUserId,
        String specialty,
        Instant occurredAt,
        Map<String, Object> newState) implements AuditableEvent {

    @Override
    public String action() {
        return "PROVIDER_REGISTERED";
    }

    @Override
    public String entityType() {
        return "ScheduleProvider";
    }

    @Override
    public UUID entityId() {
        return providerId;
    }
}
