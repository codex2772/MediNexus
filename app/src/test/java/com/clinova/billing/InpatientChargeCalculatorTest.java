package com.clinova.billing;

import static org.assertj.core.api.Assertions.assertThat;

import com.clinova.billing.InpatientChargeCalculator.LineSpec;
import com.clinova.billing.TariffService.BedDayRate;
import com.clinova.ipd.IpdDirectory.StaySegment;
import com.clinova.ipd.WardType;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/**
 * The bed-day billing arithmetic (ADR-0024 §3) is pure, so its disputed rules — day counting and
 * per-ward-type rating across a transfer — are proven deterministically here (controlled timestamps),
 * separate from the DB flow. A GENERAL-then-ICU stay yields two differently-rated lines, not one average.
 */
class InpatientChargeCalculatorTest {

    private final InpatientChargeCalculator calc = new InpatientChargeCalculator(TransferDayPolicy.CHARGE_BOTH);

    @Test
    void day_counting_is_ceil_of_24h_periods_minimum_one() {
        Instant t0 = Instant.parse("2026-03-01T10:00:00Z");
        assertThat(InpatientChargeCalculator.bedDays(t0, t0.plusSeconds(3 * 86_400))).as("exactly 3 days").isEqualTo(3);
        assertThat(InpatientChargeCalculator.bedDays(t0, t0.plusSeconds(86_400))).as("exactly 1 day").isEqualTo(1);
        assertThat(InpatientChargeCalculator.bedDays(t0, t0.plusSeconds(86_401))).as("1d+1s rounds up").isEqualTo(2);
        assertThat(InpatientChargeCalculator.bedDays(t0, t0.plusSeconds(3 * 86_400 + 4 * 3600)))
                .as("3d4h rounds up to 4").isEqualTo(4);
        assertThat(InpatientChargeCalculator.bedDays(t0, t0.plusSeconds(43_200))).as("half day → 1 (min)").isEqualTo(1);
        assertThat(InpatientChargeCalculator.bedDays(t0, t0)).as("zero → 1 (min)").isEqualTo(1);
    }

    @Test
    void transfer_across_ward_types_produces_two_differently_rated_lines() {
        Instant admit = Instant.parse("2026-03-01T10:00:00Z");
        Instant transfer = admit.plusSeconds(3 * 86_400);   // 3 days GENERAL
        Instant discharge = transfer.plusSeconds(2 * 86_400); // 2 days ICU
        List<StaySegment> stay = List.of(
                new StaySegment(WardType.GENERAL, admit, transfer),
                new StaySegment(WardType.ICU, transfer, discharge));

        Map<WardType, BedDayRate> rates = Map.of(
                WardType.GENERAL, new BedDayRate(200_000, "996311", TaxCategory.TAXABLE, 12),
                WardType.ICU, new BedDayRate(800_000, "996311", TaxCategory.TAXABLE, 12));

        List<LineSpec> lines = calc.compute(stay, (Function<WardType, BedDayRate>) rates::get);

        assertThat(lines).hasSize(2);
        LineSpec general = lines.get(0);
        LineSpec icu = lines.get(1);
        assertThat(general.wardType()).isEqualTo(WardType.GENERAL);
        assertThat(general.bedDays()).isEqualTo(3);
        assertThat(general.amountPaise()).as("3 × ₹2000").isEqualTo(600_000);
        assertThat(general.taxCategory()).isEqualTo(TaxCategory.TAXABLE);
        assertThat(general.description()).contains("GENERAL").contains("3 days");
        assertThat(icu.wardType()).isEqualTo(WardType.ICU);
        assertThat(icu.bedDays()).isEqualTo(2);
        assertThat(icu.amountPaise()).as("2 × ₹8000 — NOT averaged with GENERAL").isEqualTo(1_600_000);
        assertThat(icu.description()).contains("ICU").contains("2 days");
    }

    /**
     * PINS the live default transfer-day behavior (ADR-0024 §3, TransferDayPolicy.CHARGE_BOTH): a
     * GENERAL→ICU transfer within one 24-hour window charges a full bed-day to BOTH wards. This is NOT an
     * endorsement that it's correct — it locks the placeholder so it can't change silently before the
     * CA/business policy decision (blocker A1). When that decision lands, this test changes with the policy.
     */
    @Test
    void charge_both_default_charges_a_full_day_to_both_wards_on_a_same_window_transfer() {
        Instant admit = Instant.parse("2026-03-01T10:00:00Z");
        Instant transfer = admit.plusSeconds(4 * 3600);      // 10:00 → 14:00 GENERAL (4h)
        Instant discharge = transfer.plusSeconds(4 * 3600);  // 14:00 → 18:00 ICU (4h) — same 24h window
        List<StaySegment> stay = List.of(
                new StaySegment(WardType.GENERAL, admit, transfer),
                new StaySegment(WardType.ICU, transfer, discharge));

        Map<WardType, BedDayRate> rates = Map.of(
                WardType.GENERAL, new BedDayRate(200_000, "996311", TaxCategory.TAXABLE, 12),
                WardType.ICU, new BedDayRate(800_000, "996311", TaxCategory.TAXABLE, 12));

        List<LineSpec> lines = calc.compute(stay, (Function<WardType, BedDayRate>) rates::get);

        assertThat(lines).hasSize(2);
        assertThat(lines).allSatisfy(l -> assertThat(l.bedDays()).as("each partial segment rounds up to 1").isEqualTo(1));
        long total = lines.stream().mapToLong(LineSpec::amountPaise).sum();
        assertThat(total).as("CHARGE_BOTH: the transfer day is billed to BOTH wards (₹2000 + ₹8000)")
                .isEqualTo(1_000_000);
    }

    @Test
    void unimplemented_policies_fail_loudly_rather_than_silently_mischarging() {
        InpatientChargeCalculator apportion = new InpatientChargeCalculator(TransferDayPolicy.APPORTION);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> apportion.compute(List.of(), wt -> null))
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessageContaining("pending");
    }
}
