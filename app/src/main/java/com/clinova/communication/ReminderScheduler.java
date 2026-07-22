package com.clinova.communication;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * The time-based trigger for {@link ReminderService#pollAllTenants()} (ADR-0018 §4). Polling, not a job
 * scheduler — sufficient at v1 volume; the ADR records the exact trigger to graduate to Quartz/a
 * distributed lock. Gated {@code @ConditionalOnProperty(...matchIfMissing=false)}, so it is <b>off by
 * default</b> (and never fires in tests, which drive {@link ReminderService} directly). Enable it per
 * environment with {@code clinova.comm.reminder.scheduled=true}.
 */
@Component
@ConditionalOnProperty(name = "clinova.comm.reminder.scheduled", havingValue = "true")
public class ReminderScheduler {

    private final ReminderService reminderService;

    public ReminderScheduler(ReminderService reminderService) {
        this.reminderService = reminderService;
    }

    @Scheduled(fixedDelayString = "${clinova.comm.reminder.poll-delay-ms:300000}")
    public void poll() {
        reminderService.pollAllTenants();
    }
}
