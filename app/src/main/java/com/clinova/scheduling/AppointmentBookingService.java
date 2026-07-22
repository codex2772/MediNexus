package com.clinova.scheduling;

import com.clinova.shared.TenantContext;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Books an OPEN slot for a patient (Step 4). Concurrency correctness is the version-guarded
 * compare-and-set (ADR-0014): the loser's optimistic-lock failure is translated to
 * {@link SlotAlreadyBookedException} (→ 409). Emits {@link AppointmentBooked} into the audit rail.
 */
@Service
public class AppointmentBookingService {

    public record BookAppointmentCommand(UUID slotId, UUID patientId, UUID facilityId, BookedVia bookedVia) {
    }

    private final AppointmentSlotRepository slots;
    private final ApplicationEventPublisher events;

    public AppointmentBookingService(AppointmentSlotRepository slots, ApplicationEventPublisher events) {
        this.slots = slots;
        this.events = events;
    }

    @Transactional
    public AppointmentSlot book(BookAppointmentCommand command) {
        UUID tenantId = TenantContext.getTenant();
        if (tenantId == null) {
            throw new IllegalStateException("No tenant bound to the current request");
        }
        UUID actor = TenantContext.getActor();

        AppointmentSlot slot = slots.findById(command.slotId())
                .orElseThrow(() -> new SlotNotFoundException(command.slotId()));

        // Guard against a caller passing a facility they can act in but a slot from a different one.
        if (!slot.getFacilityId().equals(command.facilityId())) {
            throw new SlotFacilityMismatchException(command.slotId());
        }

        BookedVia via = command.bookedVia() != null ? command.bookedVia() : BookedVia.STAFF_ON_BEHALF;
        slot.book(command.patientId(), actor, via); // throws SlotAlreadyBookedException if not OPEN (in-memory)

        try {
            slots.saveAndFlush(slot); // force the versioned UPDATE now so a concurrent race surfaces here
        } catch (OptimisticLockingFailureException e) {
            // Someone else booked this slot first — the version guard rejected our write.
            throw new SlotAlreadyBookedException(command.slotId());
        }

        Map<String, Object> snapshot = new HashMap<>();
        snapshot.put("slotId", slot.getId().toString());
        snapshot.put("providerUserId", slot.getProviderUserId().toString());
        snapshot.put("patientId", command.patientId().toString());
        snapshot.put("startAt", slot.getStartAt().toString());
        snapshot.put("bookedVia", via.name());

        events.publishEvent(new AppointmentBooked(
                tenantId, actor, slot.getId(), slot.getProviderUserId(), command.patientId(),
                slot.getStartAt(), via.name(), Instant.now(), snapshot));

        return slot;
    }
}
