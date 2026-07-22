package com.clinova.lab;

import com.clinova.shared.AuditableEvent;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * {@code lab.LabTestAdded} — a test entered the catalog. The name is catalog data (not patient PII), so it may
 * appear in the audit; there is no patient linkage here.
 */
public record LabTestAdded(
        UUID tenantId, UUID actorId, UUID testId, String name,
        Instant occurredAt, Map<String, Object> newState) implements AuditableEvent {

    @Override
    public String action() {
        return "LAB_TEST_ADDED";
    }

    @Override
    public String entityType() {
        return "LabTest";
    }

    @Override
    public UUID entityId() {
        return testId;
    }
}
