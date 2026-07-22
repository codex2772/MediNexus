package com.clinova.scheduling;

import java.util.UUID;

/** Booking conflict — the slot is not OPEN (already booked, or lost the concurrent race). Maps to 409. */
class SlotAlreadyBookedException extends RuntimeException {
    SlotAlreadyBookedException(UUID slotId) {
        super("Slot already booked: " + slotId);
    }
}

/** The referenced slot does not exist for the current tenant. Maps to 404. */
class SlotNotFoundException extends RuntimeException {
    SlotNotFoundException(UUID slotId) {
        super("Slot not found: " + slotId);
    }
}

/** The request's facility does not match the slot's facility. Maps to 400. */
class SlotFacilityMismatchException extends RuntimeException {
    SlotFacilityMismatchException(UUID slotId) {
        super("Facility does not match slot: " + slotId);
    }
}
