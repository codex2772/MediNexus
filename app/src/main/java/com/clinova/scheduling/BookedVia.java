package com.clinova.scheduling;

/**
 * How a booking was initiated. Recorded on every booking so self-service later is a UI addition, not a
 * domain redesign (Step 4). Only {@link #STAFF_ON_BEHALF} is realistic in v1.
 */
public enum BookedVia {
    STAFF_ON_BEHALF,
    SELF_SERVICE
}
