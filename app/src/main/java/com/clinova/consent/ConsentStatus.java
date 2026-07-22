package com.clinova.consent;

/** A consent event's status (ADR-0019). Records are append-only; effective status = the latest record. */
public enum ConsentStatus {
    GRANTED,
    WITHDRAWN
}
