package com.clinova.pharmacy;

import java.util.UUID;

/** Domain failures for the pharmacy module (ADR-0025), mapped to HTTP status by the controllers. */
public final class PharmacyExceptions {

    private PharmacyExceptions() {
    }

    /** A referenced medicine/encounter/facility doesn't exist in the current tenant → 404. */
    public static class NotFoundException extends RuntimeException {
        public NotFoundException(String what, UUID id) {
            super(what + " not found: " + id);
        }
    }

    /** The caller's facility scope doesn't match the resource → 400. */
    public static class FacilityMismatchException extends RuntimeException {
        public FacilityMismatchException(UUID id) {
            super("Facility scope mismatch for " + id);
        }
    }

    /** Not enough stock to dispense (or the concurrent last-unit race was lost) → 409. Never negative stock. */
    public static class InsufficientStockException extends RuntimeException {
        public InsufficientStockException(UUID medicineId) {
            super("Insufficient stock for medicine: " + medicineId);
        }
    }

    /** A semantically invalid request (e.g. non-positive quantity, empty dispense) → 400. */
    public static class InvalidPharmacyRequestException extends RuntimeException {
        public InvalidPharmacyRequestException(String message) {
            super(message);
        }
    }
}
