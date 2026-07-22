package com.clinova.communication;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

/**
 * The send-window guard (ADR-0018 §5) decides hold-vs-reject, so its boundaries must be exact and
 * timezone-correct. Pure logic, so a plain unit test with crafted instants proves it deterministically —
 * no need to depend on the wall clock at test time.
 */
class SendWindowGuardTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private Instant istAt(int hour, int minute) {
        return LocalDateTime.of(2026, 7, 18, hour, minute).atZone(IST).toInstant();
    }

    @Test
    void within_the_9_to_21_window_is_allowed_at_the_edges_and_middle() {
        SendWindowGuard guard = new SendWindowGuard(9, 21, "Asia/Kolkata");
        assertThat(guard.isWithinWindow(istAt(9, 0))).as("09:00 inclusive start").isTrue();
        assertThat(guard.isWithinWindow(istAt(14, 30))).as("mid-afternoon").isTrue();
        assertThat(guard.isWithinWindow(istAt(20, 59))).as("just before close").isTrue();
    }

    @Test
    void outside_the_window_is_blocked() {
        SendWindowGuard guard = new SendWindowGuard(9, 21, "Asia/Kolkata");
        assertThat(guard.isWithinWindow(istAt(2, 0))).as("2am quiet hours").isFalse();
        assertThat(guard.isWithinWindow(istAt(8, 59))).as("one minute before open").isFalse();
        assertThat(guard.isWithinWindow(istAt(21, 0))).as("21:00 exclusive end").isFalse();
        assertThat(guard.isWithinWindow(istAt(23, 30))).as("late night").isFalse();
    }

    @Test
    void evaluates_in_ist_not_utc() {
        SendWindowGuard guard = new SendWindowGuard(9, 21, "Asia/Kolkata");
        // 05:00 UTC == 10:30 IST -> inside; 20:00 UTC == 01:30 IST next day -> outside.
        assertThat(guard.isWithinWindow(Instant.parse("2026-07-18T05:00:00Z"))).isTrue();
        assertThat(guard.isWithinWindow(Instant.parse("2026-07-18T20:00:00Z"))).isFalse();
    }

    @Test
    void end_hour_24_means_all_day() {
        SendWindowGuard guard = new SendWindowGuard(0, 24, "Asia/Kolkata");
        assertThat(guard.isWithinWindow(istAt(2, 0))).isTrue();
        assertThat(guard.isWithinWindow(istAt(23, 59))).isTrue();
    }
}
