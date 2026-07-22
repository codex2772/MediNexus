package com.clinova.audit;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Unit test for the generic audit-layer safety net (ADR-0021 §4): the redactor strips sensitive keys from
 * an audit snapshot while leaving operational fields intact. This is the net that protects {@code audit_log}
 * against a future module reintroducing PII in a snapshot — proven to work, not assumed.
 */
class PiiSnapshotRedactorTest {

    private final PiiSnapshotRedactor redactor = new PiiSnapshotRedactor();

    @Test
    void redacts_sensitive_keys_and_keeps_operational_ones() {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("status", "COMPLETED");        // operational — keep
        snapshot.put("diagnosisCode", "J06.9");      // PHI — redact
        snapshot.put("fullName", "Asha Rao");        // PII — redact
        snapshot.put("phone", "+919812345678");      // PII — redact
        snapshot.put("clinicalNotes", "sore throat"); // PHI — redact
        snapshot.put("amountPaise", 50000);          // operational — keep

        Map<String, Object> out = redactor.redact(snapshot);

        assertThat(out).containsEntry("status", "COMPLETED").containsEntry("amountPaise", 50000);
        assertThat(out.get("diagnosisCode")).isEqualTo(PiiSnapshotRedactor.REDACTED);
        assertThat(out.get("fullName")).isEqualTo(PiiSnapshotRedactor.REDACTED);
        assertThat(out.get("phone")).isEqualTo(PiiSnapshotRedactor.REDACTED);
        assertThat(out.get("clinicalNotes")).isEqualTo(PiiSnapshotRedactor.REDACTED);
    }

    @Test
    void matches_keys_case_insensitively_and_handles_null() {
        assertThat(redactor.redact(null)).isNull();
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("Recipient_Name", "Meena");
        assertThat(redactor.redact(snapshot).get("Recipient_Name")).isEqualTo(PiiSnapshotRedactor.REDACTED);
    }
}
