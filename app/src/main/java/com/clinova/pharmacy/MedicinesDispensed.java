package com.clinova.pharmacy;

import com.clinova.shared.AuditableEvent;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * {@code pharmacy.MedicinesDispensed} — a dispense transaction completed and is now billable (ADR-0025 §4).
 * The Billing module consumes this and reads the dispense detail via {@code PharmacyDirectory}. Carries only
 * ids (ADR-0021): the medicine↔patient linkage detail lives in the RLS-protected dispense records, not here.
 */
public record MedicinesDispensed(
        UUID tenantId, UUID actorId, UUID dispenseId, UUID patientId, UUID facilityId, int lineCount,
        Instant occurredAt, Map<String, Object> newState) implements AuditableEvent {

    @Override
    public String action() {
        return "MEDICINES_DISPENSED";
    }

    @Override
    public String entityType() {
        return "Dispense";
    }

    @Override
    public UUID entityId() {
        return dispenseId;
    }
}
