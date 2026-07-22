package com.clinova.billing;

import java.util.UUID;

/** The referenced invoice does not exist for the current tenant. Maps to 404. */
class InvoiceNotFoundException extends RuntimeException {
    InvoiceNotFoundException(UUID invoiceId) {
        super("Invoice not found: " + invoiceId);
    }
}

/** Invalid invoice state for the requested operation (wrong lifecycle status). Maps to 409. */
class InvoiceStateException extends RuntimeException {
    InvoiceStateException(UUID invoiceId, String reason) {
        super("Invoice state conflict (" + invoiceId + "): " + reason);
    }
}

/** The request's facility does not match the invoice's facility. Maps to 400. */
class InvoiceFacilityMismatchException extends RuntimeException {
    InvoiceFacilityMismatchException(UUID invoiceId) {
        super("Facility does not match invoice: " + invoiceId);
    }
}
