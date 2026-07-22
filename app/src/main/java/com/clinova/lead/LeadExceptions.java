package com.clinova.lead;

import java.util.UUID;

/** The referenced lead does not exist for the current tenant. Maps to 404. */
class LeadNotFoundException extends RuntimeException {
    LeadNotFoundException(UUID leadId) {
        super("Lead not found: " + leadId);
    }
}

/** Conflicting lead operation (already converted, or lost a concurrent conversion). Maps to 409. */
class LeadConflictException extends RuntimeException {
    LeadConflictException(String message) {
        super(message);
    }
}

/** The request's facility does not match the lead's facility. Maps to 400. */
class LeadFacilityMismatchException extends RuntimeException {
    LeadFacilityMismatchException(UUID leadId) {
        super("Facility does not match lead: " + leadId);
    }
}
