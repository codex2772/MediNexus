package com.clinova.iam;

import com.clinova.shared.AuditableEvent;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Emitted when a user is provisioned. Implements {@link AuditableEvent} so the audit module
 * records it — proving the audit listener is generic across modules (patient AND iam), not
 * hard-wired to one publisher.
 */
public record UserCreated(
        UUID tenantId,
        UUID actorId,
        UUID userId,
        String email,
        Instant occurredAt,
        Map<String, Object> newState) implements AuditableEvent {

    @Override
    public String action() {
        return "USER_CREATED";
    }

    @Override
    public String entityType() {
        return "AppUser";
    }

    @Override
    public UUID entityId() {
        return userId;
    }
}
