package com.clinova.lab;

import java.util.UUID;

/** Domain failures for the lab module (ADR-0026), mapped to HTTP status by the controllers. */
public final class LabExceptions {

    private LabExceptions() {
    }

    /** A referenced test/order/encounter/facility doesn't exist in the current tenant → 404. */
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

    /** A semantically invalid request (e.g. no tests on an order, blank result value) → 400. */
    public static class InvalidLabRequestException extends RuntimeException {
        public InvalidLabRequestException(String message) {
            super(message);
        }
    }

    /** A status transition that the lifecycle forbids (e.g. reporting an ORDERED order) → 409. */
    public static class InvalidLabTransitionException extends RuntimeException {
        public InvalidLabTransitionException(UUID orderId, String message) {
            super("Lab order " + orderId + ": " + message);
        }
    }

    /** A lost optimistic-lock race — two technicians transitioned the same order at once → 409. */
    public static class LabConflictException extends RuntimeException {
        public LabConflictException(UUID orderId, String message) {
            super("Lab order " + orderId + ": " + message);
        }
    }
}
