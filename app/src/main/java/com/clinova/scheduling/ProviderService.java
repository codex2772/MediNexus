package com.clinova.scheduling;

import com.clinova.shared.TenantContext;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Registers a provider's scheduling profile (Step 2). Emits {@link ProviderRegistered} to the audit rail. */
@Service
public class ProviderService {

    public record RegisterProviderCommand(UUID providerUserId, String specialty, int defaultSlotMinutes) {
    }

    private final ScheduleProviderRepository providers;
    private final ApplicationEventPublisher events;

    public ProviderService(ScheduleProviderRepository providers, ApplicationEventPublisher events) {
        this.providers = providers;
        this.events = events;
    }

    @Transactional
    public UUID registerProvider(RegisterProviderCommand command) {
        UUID tenantId = requireTenant();
        UUID actor = TenantContext.getActor();
        UUID id = UUID.randomUUID();
        providers.save(new ScheduleProvider(id, tenantId, command.providerUserId(),
                command.specialty(), command.defaultSlotMinutes()));
        events.publishEvent(new ProviderRegistered(tenantId, actor, id, command.providerUserId(),
                command.specialty(), Instant.now(),
                Map.of("providerUserId", command.providerUserId().toString(),
                        "defaultSlotMinutes", command.defaultSlotMinutes())));
        return id;
    }

    private static UUID requireTenant() {
        UUID tenantId = TenantContext.getTenant();
        if (tenantId == null) {
            throw new IllegalStateException("No tenant bound to the current request");
        }
        return tenantId;
    }
}
