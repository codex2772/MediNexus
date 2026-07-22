package com.clinova.lab;

/**
 * A manually-set result flag (ADR-0026 §3). v1 does NOT compute this from reference ranges — the technician or
 * ordering doctor sets it; structured range/delta logic is deferred. {@code CRITICAL} is recorded but there is
 * no alerting workflow yet (a flagged patient-safety gap — see the ADR / PRE_LAUNCH_BLOCKERS).
 */
public enum LabAbnormalFlag {
    NORMAL,
    ABNORMAL,
    CRITICAL
}
