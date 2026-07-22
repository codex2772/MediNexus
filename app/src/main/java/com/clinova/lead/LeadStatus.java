package com.clinova.lead;

/** Lead funnel lifecycle. CONVERTED is reached only via the conversion flow, not a generic status change. */
public enum LeadStatus {
    NEW,
    CONTACTED,
    QUALIFIED,
    CONVERTED,
    LOST
}
