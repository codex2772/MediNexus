package com.clinova.lab;

/**
 * The lab order lifecycle (ADR-0026 §1): {@code ORDERED → COLLECTED → RESULTED → REPORTED}, or
 * {@code CANCELLED} before results exist. {@code REPORTED} and {@code CANCELLED} are terminal; a correction to
 * a reported order is a new appended {@link LabResult}, never a status change.
 */
public enum LabOrderStatus {
    ORDERED,
    COLLECTED,
    RESULTED,
    REPORTED,
    CANCELLED
}
