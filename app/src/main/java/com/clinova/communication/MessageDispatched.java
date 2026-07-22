package com.clinova.communication;

import com.clinova.shared.AuditableEvent;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * {@code communication.MessageDispatched} — a message reached a terminal state (SENT or FAILED) and was
 * persisted. Rides the proven audit rail (ADR-0006): every message-request write is audited (ADR-0018
 * §7). QUEUED is transient (created then dispatched in the same tx), so the terminal event captures it.
 */
public record MessageDispatched(
        UUID tenantId,
        UUID actorId,
        UUID messageId,
        MessageStatus status,
        MessageChannel channel,
        TriggerType triggerType,
        Instant occurredAt,
        Map<String, Object> newState) implements AuditableEvent {

    @Override
    public String action() {
        return status == MessageStatus.SENT ? "MESSAGE_SENT" : "MESSAGE_FAILED";
    }

    @Override
    public String entityType() {
        return "MessageRequest";
    }

    @Override
    public UUID entityId() {
        return messageId;
    }
}
