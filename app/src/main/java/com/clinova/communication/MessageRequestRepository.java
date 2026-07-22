package com.clinova.communication;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MessageRequestRepository extends JpaRepository<MessageRequest, UUID> {

    /** Fast pre-check for reminder idempotency; the unique constraint is the authoritative guard (ADR-0018 §6). */
    boolean existsByAppointmentIdAndReminderType(UUID appointmentId, String reminderType);
}
