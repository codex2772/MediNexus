package com.clinova.encounter;

import java.util.UUID;

/** The referenced encounter does not exist for the current tenant. Maps to 404. */
class EncounterNotFoundException extends RuntimeException {
    EncounterNotFoundException(UUID encounterId) {
        super("Encounter not found: " + encounterId);
    }
}

/** Conflicting encounter operation (already completed, or lost a concurrent completion). Maps to 409. */
class EncounterConflictException extends RuntimeException {
    EncounterConflictException(UUID encounterId, String reason) {
        super("Encounter conflict (" + encounterId + "): " + reason);
    }
}

/** The request's facility does not match the encounter's facility. Maps to 400. */
class EncounterFacilityMismatchException extends RuntimeException {
    EncounterFacilityMismatchException(UUID encounterId) {
        super("Facility does not match encounter: " + encounterId);
    }
}
