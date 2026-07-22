package com.clinova.consent;

/**
 * The purpose a consent record governs (ADR-0019). DPDP requires <b>purpose-specific</b> consent, so
 * these are genuinely separate: a subject may withdraw marketing while still receiving transactional
 * treatment messages (appointment/billing reminders).
 */
public enum ConsentPurpose {
    /** Promotional / growth outreach — e.g. a manual Lead follow-up. */
    MARKETING_COMMUNICATION,
    /** Transactional care messaging — e.g. appointment reminders, billing notices. */
    TREATMENT_COMMUNICATION
}
