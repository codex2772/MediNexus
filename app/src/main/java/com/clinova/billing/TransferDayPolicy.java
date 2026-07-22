package com.clinova.billing;

/**
 * How the bed-day on a <b>transfer boundary</b> is charged (ADR-0024 §3) — the single, named home for a
 * decision that was previously an emergent consequence of per-segment day rounding.
 *
 * <p>When a patient transfers wards within one 24-hour window, both segments' partial days round up. The
 * policy for that shared day is a <b>business/CA-confirmation decision</b> (blocker A1), not settled here.
 * The default is {@link #CHARGE_BOTH} — the behavior already live — made explicit and isolated so the
 * eventual policy call is a one-line change, not a calculator rewrite.
 */
public enum TransferDayPolicy {

    /**
     * <b>Placeholder default (live behavior).</b> Each segment's started 24-hour period is a full bed-day,
     * so a transfer within one window charges a bed-day to <b>both</b> wards (each held the bed that day).
     * Pinned by a test; pending the CA/business policy decision (ADR-0024 §3, PRE_LAUNCH_BLOCKERS A1).
     */
    CHARGE_BOTH,

    /** Split the shared transfer day pro-rata between the two wards. NOT implemented — pending the policy call. */
    APPORTION,

    /** Assign the whole transfer day to one ward (typically the last / higher-acuity). NOT implemented — pending. */
    ASSIGN_TO_LAST_WARD
}
