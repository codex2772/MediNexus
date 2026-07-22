package com.clinova.scheduling;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AppointmentSlotRepository extends JpaRepository<AppointmentSlot, UUID> {

    /** BOOKED slots starting within a window — the reminder poller's source query (ADR-0018 §4). RLS-scoped. */
    List<AppointmentSlot> findByStateAndStartAtBetween(SlotState state, Instant from, Instant to);

    /** A provider's slots (any state) within a time window — the availability day/week view (ADR-0027). RLS-scoped. */
    List<AppointmentSlot> findByProviderUserIdAndStartAtBetweenOrderByStartAtAsc(
            UUID providerUserId, Instant from, Instant to);

    /** A patient's appointments (booked slots), most recent first — the patient detail "Care activity" wiring. RLS-scoped. */
    List<AppointmentSlot> findByPatientIdOrderByStartAtDesc(UUID patientId);
}
