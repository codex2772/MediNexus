package com.clinova.consent;

/**
 * How a consent event was captured (ADR-0019) — part of the compliance evidence (proof of <i>how</i>
 * consent was obtained/withdrawn). {@link #MIGRATED_LEGACY} marks records created by the V11 migration
 * from the retired {@code do_not_contact} flag, so migrated opt-outs are distinguishable from real captures.
 */
public enum CapturedVia {
    RECEPTION_VERBAL,
    DIGITAL_FORM,
    WHATSAPP_OPT_IN,
    MIGRATED_LEGACY
}
