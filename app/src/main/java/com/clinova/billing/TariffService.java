package com.clinova.billing;

import com.clinova.ipd.WardType;
import com.clinova.shared.TenantContext;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Bed-day tariffs (ADR-0024 §2): a per-{@code (facility, ward-type)} rate as data. Where no row exists,
 * sensible config defaults apply — so the system works out of the box while a real, CA-reviewed rate
 * schedule slots in. Every change is audited (rates are money).
 *
 * <p><b>Placeholder posture (ADR-0017):</b> bed charges are TAXABLE, but the default rate/HSN/GST-category
 * are unreviewed defaults, not asserted-correct — a CA sets the real values per ward type.
 */
@Service
public class TariffService {

    /** What the charge calculator needs for one ward type. */
    public record BedDayRate(long ratePaise, String hsnSacCode, TaxCategory taxCategory, int gstRatePercent) {
    }

    public record SetTariffCommand(UUID facilityId, WardType wardType, long ratePaise, String hsnSacCode,
                                   TaxCategory taxCategory, int gstRatePercent) {
    }

    private final BedDayTariffRepository tariffs;
    private final ApplicationEventPublisher events;
    private final long generalPaise;
    private final long icuPaise;
    private final long privatePaise;
    private final int defaultGstRate;
    private final String defaultHsnSac;

    public TariffService(BedDayTariffRepository tariffs, ApplicationEventPublisher events,
                         @Value("${clinova.billing.bed-day.general-rate-paise:200000}") long generalPaise,
                         @Value("${clinova.billing.bed-day.icu-rate-paise:800000}") long icuPaise,
                         @Value("${clinova.billing.bed-day.private-rate-paise:500000}") long privatePaise,
                         @Value("${clinova.billing.bed-day.gst-rate-percent:12}") int defaultGstRate,
                         @Value("${clinova.billing.bed-day.hsn-sac:996311}") String defaultHsnSac) {
        this.tariffs = tariffs;
        this.events = events;
        this.generalPaise = generalPaise;
        this.icuPaise = icuPaise;
        this.privatePaise = privatePaise;
        this.defaultGstRate = defaultGstRate;
        this.defaultHsnSac = defaultHsnSac;
    }

    /** Set/update the rate for a (facility, ward-type). Audited. */
    @Transactional
    public UUID setTariff(SetTariffCommand command) {
        UUID tenantId = requireTenant();
        UUID actor = TenantContext.getActor();
        BedDayTariff tariff = tariffs.findByFacilityIdAndWardType(command.facilityId(), command.wardType())
                .orElse(null);
        UUID id;
        if (tariff == null) {
            id = UUID.randomUUID();
            tariff = new BedDayTariff(id, tenantId, command.facilityId(), command.wardType(), command.ratePaise(),
                    command.hsnSacCode(), command.taxCategory(), command.gstRatePercent());
        } else {
            id = tariff.getId();
            tariff.update(command.ratePaise(), command.hsnSacCode(), command.taxCategory(), command.gstRatePercent());
        }
        tariffs.save(tariff);
        events.publishEvent(new BedDayTariffSet(tenantId, actor, id, command.facilityId(),
                command.wardType().name(), command.ratePaise(), Instant.now(),
                Map.of("facilityId", command.facilityId().toString(), "wardType", command.wardType().name(),
                        "ratePaise", command.ratePaise(), "taxCategory", command.taxCategory().name(),
                        "gstRatePercent", command.gstRatePercent())));
        return id;
    }

    /** The effective rate for a ward type at a facility — the tariff row, or the config default. RLS-scoped. */
    @Transactional(readOnly = true)
    public BedDayRate rateFor(UUID facilityId, WardType wardType) {
        return tariffs.findByFacilityIdAndWardType(facilityId, wardType)
                .map(t -> new BedDayRate(t.getRatePaise(), t.getHsnSacCode(), t.getTaxCategory(), t.getGstRatePercent()))
                .orElseGet(() -> new BedDayRate(defaultRatePaise(wardType), defaultHsnSac, TaxCategory.TAXABLE, defaultGstRate));
    }

    private long defaultRatePaise(WardType wardType) {
        return switch (wardType) {
            case ICU -> icuPaise;
            case PRIVATE -> privatePaise;
            case GENERAL -> generalPaise;
        };
    }

    private static UUID requireTenant() {
        UUID tenantId = TenantContext.getTenant();
        if (tenantId == null) {
            throw new IllegalStateException("No tenant bound to the current request");
        }
        return tenantId;
    }
}
