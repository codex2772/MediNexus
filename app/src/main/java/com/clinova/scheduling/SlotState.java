package com.clinova.scheduling;

/** Slot lifecycle. CANCELLED is deliberately absent — cancellation is deferred (see SPINE.md). */
public enum SlotState {
    OPEN,
    BOOKED
}
