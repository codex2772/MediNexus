package com.clinova.tenant;

import com.clinova.shared.TenantContext;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Registers/updates a facility's GST registration (ADR-0017). Emits {@link FacilityRegistered} → audit. */
@Service
public class FacilityService {

    public record RegisterFacilityCommand(UUID facilityId, String name, String gstin, String legalName,
                                          String addressLine, String stateCode) {
    }

    private final FacilityRepository facilities;
    private final ApplicationEventPublisher events;

    public FacilityService(FacilityRepository facilities, ApplicationEventPublisher events) {
        this.facilities = facilities;
        this.events = events;
    }

    @Transactional
    public UUID registerFacility(RegisterFacilityCommand c) {
        UUID tenantId = TenantContext.getTenant();
        if (tenantId == null) {
            throw new IllegalStateException("No tenant bound to the current request");
        }
        UUID actor = TenantContext.getActor();
        facilities.save(new Facility(c.facilityId(), tenantId, c.name(), c.gstin(), c.legalName(),
                c.addressLine(), c.stateCode()));
        events.publishEvent(new FacilityRegistered(tenantId, actor, c.facilityId(), c.gstin(), Instant.now(),
                Map.of("gstin", String.valueOf(c.gstin()), "stateCode", String.valueOf(c.stateCode()))));
        return c.facilityId();
    }
}
