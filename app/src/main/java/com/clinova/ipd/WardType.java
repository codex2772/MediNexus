package com.clinova.ipd;

/** Ward category (ADR-0023). A plain enum for now — no per-type billing/tariff logic yet (deferred seam). */
public enum WardType {
    GENERAL,
    ICU,
    PRIVATE
}
