package com.clinova.consent;

/** Who a consent record is about (ADR-0019). A record references a Lead OR a Patient — never both. */
public enum ConsentSubjectType {
    LEAD,
    PATIENT
}
