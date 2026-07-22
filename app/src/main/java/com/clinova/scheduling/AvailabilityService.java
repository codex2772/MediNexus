package com.clinova.scheduling;

import com.clinova.shared.TenantContext;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creates individual bookable slots (Step 3 — no recurring rules yet). Emits {@link SlotCreated} to the
 * audit rail (closing the Step 1 gap).
 */
@Service
public class AvailabilityService {

    public record OpenSlotCommand(UUID providerUserId, UUID facilityId, UUID departmentId,
                                  Instant startAt, Instant endAt) {
    }

    private final AppointmentSlotRepository slots;
    private final ApplicationEventPublisher events;

    public AvailabilityService(AppointmentSlotRepository slots, ApplicationEventPublisher events) {
        this.slots = slots;
        this.events = events;
    }

    @Transactional
    public UUID openSlot(OpenSlotCommand command) {
        UUID tenantId = TenantContext.getTenant();
        if (tenantId == null) {
            throw new IllegalStateException("No tenant bound to the current request");
        }
        UUID actor = TenantContext.getActor();
        UUID id = UUID.randomUUID();
        slots.save(AppointmentSlot.open(id, tenantId, command.providerUserId(), command.facilityId(),
                command.departmentId(), command.startAt(), command.endAt()));
        events.publishEvent(new SlotCreated(tenantId, actor, id, command.providerUserId(),
                command.facilityId(), command.startAt(), Instant.now(),
                Map.of("providerUserId", command.providerUserId().toString(),
                        "facilityId", command.facilityId().toString(),
                        "startAt", command.startAt().toString())));
        return id;
    }
}
