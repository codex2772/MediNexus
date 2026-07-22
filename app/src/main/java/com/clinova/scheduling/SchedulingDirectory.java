package com.clinova.scheduling;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Scheduling's public lookup API. The {@code communication} reminder poller (ADR-0018 §4) asks
 * "which booked appointments start within the reminder window?" without reaching into Scheduling
 * internals — and crucially without Scheduling knowing anything about reminders. Reminder state lives
 * entirely in the communication module (ADR-0018 §6); Scheduling only answers about slots.
 */
@Service
public class SchedulingDirectory {

    /** A booked appointment due for a reminder — the minimal fields the sender needs. RLS-scoped. */
    public record DueAppointment(UUID appointmentId, UUID patientId, UUID facilityId, Instant startAt) {
    }

    private final AppointmentSlotRepository slots;

    public SchedulingDirectory(AppointmentSlotRepository slots) {
        this.slots = slots;
    }

    @Transactional(readOnly = true)
    public List<DueAppointment> findBookedStartingBetween(Instant from, Instant to) {
        return slots.findByStateAndStartAtBetween(SlotState.BOOKED, from, to).stream()
                .map(s -> new DueAppointment(s.getId(), s.getPatientId(), s.getFacilityId(), s.getStartAt()))
                .toList();
    }
}
