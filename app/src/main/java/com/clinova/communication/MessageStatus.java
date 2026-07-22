package com.clinova.communication;

/** Lifecycle of a {@link MessageRequest}. QUEUED is transient (created then dispatched in the same tx). */
public enum MessageStatus {
    QUEUED,
    SENT,
    FAILED
}
