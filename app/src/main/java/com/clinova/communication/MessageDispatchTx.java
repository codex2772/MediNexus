package com.clinova.communication;

import com.clinova.communication.MessageProvider.SendOutcome;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The two transactional halves of a reminder send, kept on a separate bean so their boundaries sit
 * <b>between</b> the provider call, not around it (ADR-0018 §6). Crucially, {@link #insertQueued} lets a
 * unique-constraint violation propagate OUT of its {@code REQUIRES_NEW} transaction: the caller catches
 * it after the transaction has already rolled back, so we never hit {@code UnexpectedRollbackException}
 * (which is what happens if you catch a flush failure inside the same transaction and then commit).
 */
@Component
public class MessageDispatchTx {

    private final MessageRequestRepository messages;
    private final ApplicationEventPublisher events;

    public MessageDispatchTx(MessageRequestRepository messages, ApplicationEventPublisher events) {
        this.messages = messages;
        this.events = events;
    }

    /**
     * Insert the QUEUED reminder in its own transaction. Throws {@code DataIntegrityViolationException}
     * (propagated, not swallowed) if a concurrent poll already claimed this (appointment, reminderType) —
     * the DB rejecting the second writer (ADR-0018 §6).
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public UUID insertQueued(MessageRequest message) {
        messages.saveAndFlush(message);
        return message.getId();
    }

    /** Record the provider outcome on the already-persisted message and audit it (ADR-0018 §7). */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void finalizeSend(UUID messageId, SendOutcome outcome, UUID actor) {
        MessageRequest message = messages.findById(messageId).orElseThrow();
        if (outcome.accepted()) {
            message.markSent(outcome.providerRef());
        } else {
            message.markFailed(outcome.failureReason());
        }
        messages.save(message);

        Map<String, Object> snapshot = new HashMap<>();
        snapshot.put("channel", message.getChannel().name());
        snapshot.put("templateKey", message.getTemplateKey());
        snapshot.put("triggerType", message.getTriggerType().name());
        snapshot.put("status", message.getStatus().name());
        events.publishEvent(new MessageDispatched(message.getTenantId(), actor, message.getId(),
                message.getStatus(), message.getChannel(), message.getTriggerType(), Instant.now(), snapshot));
    }
}
