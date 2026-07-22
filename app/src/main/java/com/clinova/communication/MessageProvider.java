package com.clinova.communication;

/**
 * The seam between domain logic and the actual SMS/WhatsApp vendor (ADR-0018 §1). Callers depend only
 * on this interface; the concrete provider is chosen by configuration, exactly as ADR-0012 decoupled
 * JWT issuance from verification so SSO becomes a config swap.
 *
 * <p>The default bean is {@link LoggingMessageProvider} (zero external calls). A real provider
 * (MSG91/Gupshup, etc.) is added later as a {@code @ConditionalOnProperty} bean reading credentials
 * from the environment — never committed — and, superseding the {@code @ConditionalOnMissingBean}
 * default, requires no code change in any caller.
 */
public interface MessageProvider {

    /** What the provider needs to send one message — no domain types, no persistence. */
    record OutboundMessage(MessageChannel channel, String recipientPhone, String templateKey, String content) {
    }

    /** Outcome of a send. {@code providerRef} is the vendor's message id when one is returned. */
    record SendOutcome(boolean accepted, String providerRef, String failureReason) {
        public static SendOutcome accepted(String providerRef) {
            return new SendOutcome(true, providerRef, null);
        }

        public static SendOutcome rejected(String reason) {
            return new SendOutcome(false, null, reason);
        }
    }

    SendOutcome send(OutboundMessage message);
}
