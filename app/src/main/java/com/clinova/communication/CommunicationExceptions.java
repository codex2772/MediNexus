package com.clinova.communication;

import java.util.UUID;

/** Domain failures for the communication module, mapped to HTTP status by the controller (ADR-0018). */
public final class CommunicationExceptions {

    private CommunicationExceptions() {
    }

    /** Recipient (Lead/Patient) not found in the current tenant. */
    public static class RecipientNotFoundException extends RuntimeException {
        public RecipientNotFoundException(UUID id) {
            super("Recipient not found: " + id);
        }
    }

    /** No usable phone number to send to. */
    public static class NoRecipientPhoneException extends RuntimeException {
        public NoRecipientPhoneException(UUID id) {
            super("Recipient has no phone: " + id);
        }
    }

    /** Recipient has opted out (DPDP consent v1, ADR-0018 §3) — the send is suppressed. */
    public static class RecipientOptedOutException extends RuntimeException {
        public RecipientOptedOutException(UUID id) {
            super("Recipient has opted out of contact: " + id);
        }
    }

    /** Manual send attempted outside the permitted send window (ADR-0018 §5) — rejected, not queued. */
    public static class OutsideSendWindowException extends RuntimeException {
        public OutsideSendWindowException() {
            super("Outside the permitted send window");
        }
    }
}
