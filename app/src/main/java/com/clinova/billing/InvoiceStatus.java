package com.clinova.billing;

/**
 * The invoice's HUMAN lifecycle status. The paid-state (UNPAID/PARTIALLY_PAID/PAID) is NOT stored here —
 * it is derived at read time from the sum of immutable payment rows (ADR-0016), so recording a payment
 * never contends on the invoice row.
 */
public enum InvoiceStatus {
    DRAFT,
    ISSUED,
    CANCELLED
}
