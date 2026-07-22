package com.clinova.ipd;

/** Admission lifecycle (ADR-0023). DISCHARGED is terminal + immutable (like a COMPLETED encounter). */
public enum AdmissionStatus {
    ADMITTED,
    DISCHARGED
}
