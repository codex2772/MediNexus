package com.clinova.tenant;

import com.clinova.shared.AuditableEvent;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** {@code tenant.FacilityRegistered} — facility GST registration (a tax-config change). Audited (ADR-0017). */
public record FacilityRegistered(
        UUID tenantId,
        UUID actorId,
        UUID facilityId,
        String gstin,
        Instant occurredAt,
        Map<String, Object> newState) implements AuditableEvent {

    @Override
    public String action() {
        return "FACILITY_REGISTERED";
    }

    @Override
    public String entityType() {
        return "Facility";
    }

    @Override
    public UUID entityId() {
        return facilityId;
    }
}
