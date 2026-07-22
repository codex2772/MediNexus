package com.clinova.ipd;

import java.util.UUID;

/** Domain failures for the IPD module (ADR-0023), mapped to HTTP status by the controllers. */
public final class IpdExceptions {

    private IpdExceptions() {
    }

    /** A referenced ward/bed/admission/patient/doctor doesn't exist in the current tenant → 404. */
    public static class NotFoundException extends RuntimeException {
        public NotFoundException(String what, UUID id) {
            super(what + " not found: " + id);
        }
    }

    /** The caller's facility scope doesn't match the resource's facility → 400. */
    public static class FacilityMismatchException extends RuntimeException {
        public FacilityMismatchException(UUID id) {
            super("Facility scope mismatch for " + id);
        }
    }

    /**
     * The bed transition lost the race, or the bed isn't in the required state (occupy a non-VACANT bed /
     * vacate a non-OCCUPIED bed) → 409. This is the "double-booking" guard surfacing (versioned transition
     * or the active-assignment unique index).
     */
    public static class BedUnavailableException extends RuntimeException {
        public BedUnavailableException(UUID bedId) {
            super("Bed is not available: " + bedId);
        }
    }

    /** Operating on an admission that isn't ADMITTED (e.g. transferring/discharging a discharged one) → 409. */
    public static class AdmissionNotActiveException extends RuntimeException {
        public AdmissionNotActiveException(UUID admissionId) {
            super("Admission is not active: " + admissionId);
        }
    }

    /** A semantically invalid request (e.g. transfer to the bed already occupied by the admission) → 400. */
    public static class InvalidIpdRequestException extends RuntimeException {
        public InvalidIpdRequestException(String message) {
            super(message);
        }
    }
}
