package com.clinova.communication;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Quiet-hours / TRAI promotional send-window guard (ADR-0018 §5). Config-driven, evaluated in a fixed
 * zone (IST by default). Behaviour when outside the window is the caller's decision — manual sends
 * REJECT, reminders HOLD — but neither silently drops.
 */
@Component
public class SendWindowGuard {

    private final int startHour;
    private final int endHour;
    private final ZoneId zone;

    public SendWindowGuard(
            @Value("${clinova.comm.send-window.start-hour:9}") int startHour,
            @Value("${clinova.comm.send-window.end-hour:21}") int endHour,
            @Value("${clinova.comm.zone:Asia/Kolkata}") String zone) {
        this.startHour = startHour;
        this.endHour = endHour;
        this.zone = ZoneId.of(zone);
    }

    /** True if {@code at} falls within [startHour, endHour) local time. {@code end-hour: 24} means end-of-day. */
    public boolean isWithinWindow(Instant at) {
        LocalTime local = at.atZone(zone).toLocalTime();
        LocalTime start = LocalTime.of(startHour, 0);
        LocalTime end = endHour >= 24 ? LocalTime.MAX : LocalTime.of(endHour, 0);
        return !local.isBefore(start) && local.isBefore(end);
    }

    public boolean isWithinWindow() {
        return isWithinWindow(Instant.now());
    }
}
