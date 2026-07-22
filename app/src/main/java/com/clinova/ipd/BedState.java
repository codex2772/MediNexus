package com.clinova.ipd;

/** A bed's current occupancy (ADR-0023). The transition is guarded by an optimistic {@code @Version}. */
public enum BedState {
    VACANT,
    OCCUPIED
}
