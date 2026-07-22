package com.clinova.billing;

/**
 * GST tax category of a line item (ADR-0017). Consultation defaults to EXEMPT; the model supports
 * TAXABLE for non-exempt services. Actual categorisation must be CA-reviewed (this is not tax advice).
 */
public enum TaxCategory {
    EXEMPT,
    TAXABLE
}
