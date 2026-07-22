package com.clinova.audit;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Generic safety net (ADR-0021 §4): redacts known PII/PHI keys from an audit {@code new_state} snapshot
 * before it is persisted to {@code audit_log}. One place, covering every current and future module — so a
 * module that accidentally puts a sensitive value in a snapshot can't turn the audit trail into a plaintext
 * shadow copy of the data ADR-0020 encrypted.
 *
 * <p>Key-name based and intentionally over-inclusive: a benign field that happens to share a sensitive key
 * name gets redacted too — over-redaction is the safe failure mode (the audit still records the action, it
 * just omits a value). <b>Limitation (flagged in ADR-0021):</b> this protects {@code audit_log} only; it
 * cannot protect {@code event_publication}, which the framework writes before this runs — that relies on
 * events carrying no PII (the fix in ADR-0021 §3) plus the raw-SQL test.
 */
@Component
public class PiiSnapshotRedactor {

    static final String REDACTED = "[redacted]";

    /** Lower-cased sensitive key names (ADR-0020 fields + common variants + staff identity). */
    private static final Set<String> SENSITIVE_KEYS = Set.of(
            "fullname", "full_name", "phone", "contactname", "contact_name",
            "contactphone", "contact_phone", "contactemail", "contact_email", "email",
            "clinicalnotes", "clinical_notes", "diagnosis", "diagnosiscode", "diagnosis_code",
            "prescription", "recipientname", "recipient_name", "displayname", "display_name", "address");

    /** Returns a copy of {@code snapshot} with sensitive values replaced by a redaction marker. */
    public Map<String, Object> redact(Map<String, Object> snapshot) {
        if (snapshot == null || snapshot.isEmpty()) {
            return snapshot;
        }
        Map<String, Object> redacted = new LinkedHashMap<>(snapshot.size());
        for (Map.Entry<String, Object> entry : snapshot.entrySet()) {
            boolean sensitive = entry.getKey() != null
                    && SENSITIVE_KEYS.contains(entry.getKey().toLowerCase());
            redacted.put(entry.getKey(), sensitive ? REDACTED : entry.getValue());
        }
        return redacted;
    }
}
