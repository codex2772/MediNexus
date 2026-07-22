package com.clinova.billing;

import com.clinova.billing.TariffService.BedDayRate;
import com.clinova.ipd.IpdDirectory.StaySegment;
import com.clinova.ipd.WardType;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Turns an admission's occupancy segments into bed-day charge lines (ADR-0024 §3). Pure and deterministic
 * (no I/O) so the disputed billing arithmetic — the day-counting rule and per-ward-type rating — is
 * unit-testable in isolation. A stay spanning GENERAL then ICU yields TWO differently-rated lines, never
 * one averaged charge.
 *
 * <p>The transfer-boundary day is governed by a single named {@link TransferDayPolicy} (default
 * {@code CHARGE_BOTH}, the live placeholder) — not buried in the arithmetic — so the pending business/CA
 * policy call (blocker A1) is a one-line change here.
 */
@Component
public class InpatientChargeCalculator {

    /** A computed charge line (before it becomes an InvoiceLineItem). */
    public record LineSpec(String description, long amountPaise, String hsnSacCode, TaxCategory taxCategory,
                           int gstRatePercent, long bedDays, WardType wardType) {
    }

    private final TransferDayPolicy transferDayPolicy;

    public InpatientChargeCalculator(
            @Value("${clinova.billing.bed-day.transfer-day-policy:CHARGE_BOTH}") TransferDayPolicy transferDayPolicy) {
        this.transferDayPolicy = transferDayPolicy;
    }

    /**
     * <b>Day-counting rule (ADR-0024 §3, a stated deliberate policy):</b> each segment is charged
     * {@code max(1, ceil(duration / 24h))} — any started 24-hour period of occupancy counts as a full
     * bed-day; a stay shorter than a day is one day. Per segment, so a transfer within the same 24h window
     * can charge a bed-day to both wards (flagged business/CA-policy item).
     */
    public static long bedDays(Instant from, Instant to) {
        long seconds = Math.max(0, Duration.between(from, to).getSeconds());
        long ceilDays = (seconds + 86_399) / 86_400; // ceil to whole days
        return Math.max(1, ceilDays);
    }

    /** One {@link LineSpec} per segment, priced at that ward type's rate, per the {@link TransferDayPolicy}. */
    public List<LineSpec> compute(List<StaySegment> segments, Function<WardType, BedDayRate> rateLookup) {
        return switch (transferDayPolicy) {
            case CHARGE_BOTH -> chargeBoth(segments, rateLookup);
            // The two alternative policies are named but not built — implementing one of them here is the
            // one-line home for the pending business/CA decision (ADR-0024 §3, PRE_LAUNCH_BLOCKERS A1).
            case APPORTION, ASSIGN_TO_LAST_WARD -> throw new UnsupportedOperationException(
                    transferDayPolicy + " transfer-day policy is not implemented — pending the CA/business "
                            + "policy decision (ADR-0024 §3, PRE_LAUNCH_BLOCKERS A1)");
        };
    }

    /**
     * The live default: each segment's day count is computed independently, so a transfer within one 24-hour
     * window charges a full bed-day to both wards. Pinned by {@code InpatientChargeCalculatorTest}.
     */
    private List<LineSpec> chargeBoth(List<StaySegment> segments, Function<WardType, BedDayRate> rateLookup) {
        return segments.stream().map(segment -> {
            long days = bedDays(segment.fromTs(), segment.toTs());
            BedDayRate rate = rateLookup.apply(segment.wardType());
            long amount = days * rate.ratePaise();
            String description = segment.wardType() + " ward bed charge (" + days + " day" + (days == 1 ? "" : "s") + ")";
            return new LineSpec(description, amount, rate.hsnSacCode(), rate.taxCategory(),
                    rate.gstRatePercent(), days, segment.wardType());
        }).toList();
    }
}
