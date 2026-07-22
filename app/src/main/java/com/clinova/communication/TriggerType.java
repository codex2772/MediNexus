package com.clinova.communication;

/** What caused a send: a human (MANUAL) or a time-based automation. The reminder is our first (ADR-0018 §4). */
public enum TriggerType {
    MANUAL,
    APPOINTMENT_REMINDER
}
