package com.clinova.billing;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

/** Indian financial year (Apr–Mar) helper for GST invoice numbering (ADR-0017). */
public final class FinancialYears {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private FinancialYears() {
    }

    /** e.g. 2026-05-xx → "2026-2027"; 2026-02-xx → "2025-2026". */
    public static String of(Instant instant) {
        LocalDate date = instant.atZone(IST).toLocalDate();
        int startYear = date.getMonthValue() >= 4 ? date.getYear() : date.getYear() - 1;
        return startYear + "-" + (startYear + 1);
    }

    /** "2026-2027" → "26-27" for compact invoice numbers. */
    public static String shortForm(String financialYear) {
        String[] parts = financialYear.split("-");
        return parts[0].substring(2) + "-" + parts[1].substring(2);
    }
}
