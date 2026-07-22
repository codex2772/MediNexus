package com.clinova.billing;

import com.clinova.shared.AuditableEvent;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** {@code billing.BedDayTariffSet} — a bed-day rate was created/updated (ADR-0024 §7). Audited (rates are money). */
public record BedDayTariffSet(
        UUID tenantId, UUID actorId, UUID tariffId, UUID facilityId, String wardType, long ratePaise,
        Instant occurredAt, Map<String, Object> newState) implements AuditableEvent {

    @Override
    public String action() {
        return "BED_DAY_TARIFF_SET";
    }

    @Override
    public String entityType() {
        return "BedDayTariff";
    }

    @Override
    public UUID entityId() {
        return tariffId;
    }
}
