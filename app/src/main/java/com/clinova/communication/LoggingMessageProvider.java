package com.clinova.communication;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Default provider (ADR-0018 §1): logs the message and reports success, making <b>zero external
 * calls</b>. This is the honest state until TRAI-DLT / WhatsApp registration exists (the pre-launch
 * blocker, ADR-0018 §2) — we deliberately do not ship a fake HTTP client that implies readiness.
 *
 * <p>Registered as the default {@link MessageProvider} bean by {@link CommunicationConfig} via
 * {@code @ConditionalOnMissingBean}, so a real provider bean supersedes it purely by being present.
 */
public class LoggingMessageProvider implements MessageProvider {

    private static final Logger log = LoggerFactory.getLogger(LoggingMessageProvider.class);

    @Override
    public SendOutcome send(OutboundMessage message) {
        log.info("[STUB PROVIDER] would send {} to {} (template={}): {}",
                message.channel(), message.recipientPhone(), message.templateKey(), message.content());
        return SendOutcome.accepted("stub-" + UUID.randomUUID());
    }
}
