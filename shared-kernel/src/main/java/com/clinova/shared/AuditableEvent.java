package com.clinova.shared;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Marker for any domain event that must produce an audit record (ADR-0006 event backbone,
 * §14 audit). Publishing modules (patient, iam, ...) emit concrete events implementing this;
 * the audit module listens for the interface, so it never depends on the publishers' concrete
 * types — keeping the module boundary clean (verified by {@code ApplicationModules.verify()}).
 */
public interface AuditableEvent {

    UUID tenantId();

    UUID actorId();

    /** e.g. {@code PATIENT_REGISTERED}. */
    String action();

    /** e.g. {@code Patient}. */
    String entityType();

    UUID entityId();

    Instant occurredAt();

    /** Snapshot/diff of the written state, persisted as JSONB. */
    Map<String, Object> newState();
}
