package com.clinova.communication;

/**
 * The small, fixed set of message templates (ADR-0018 §2 — no authoring UI, no broadcast). The bodies
 * here are <b>illustrative</b>: before real sending, each must be reconciled with a TRAI-DLT-registered
 * (SMS) / Meta-approved (WhatsApp) template — content that isn't registered is rejected by operators
 * (the pre-launch blocker in ADR-0018 §2). {@code %s} placeholders are filled by the sending service.
 */
public enum MessageTemplate {

    LEAD_FOLLOW_UP("Hi %s, following up on your enquiry with our clinic. Reply to this message to book a visit."),
    APPOINTMENT_REMINDER("Hi %s, a reminder of your appointment on %s. Please arrive 10 minutes early.");

    private final String body;

    MessageTemplate(String body) {
        this.body = body;
    }

    public String render(Object... args) {
        return String.format(body, args);
    }
}
