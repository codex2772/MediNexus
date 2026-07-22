package com.clinova.ipd;

import com.clinova.ipd.IpdExceptions.FacilityMismatchException;
import com.clinova.ipd.IpdExceptions.NotFoundException;
import com.clinova.shared.TenantContext;
import com.clinova.tenant.FacilityDirectory;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * IPD infrastructure setup (ADR-0023 §3): create wards and beds. ORGADMIN only (facility infrastructure,
 * like facility registration) — RBAC at the controller. Reuses the existing {@link FacilityDirectory}
 * (one-way {@code ipd → tenant}); no parallel facility concept.
 */
@Service
public class WardBedService {

    public record CreateWardCommand(UUID facilityId, UUID departmentId, String name, WardType wardType) {
    }

    public record CreateBedCommand(UUID wardId, String identifier, UUID facilityId) {
    }

    private final WardRepository wards;
    private final BedRepository beds;
    private final FacilityDirectory facilities;
    private final ApplicationEventPublisher events;

    public WardBedService(WardRepository wards, BedRepository beds, FacilityDirectory facilities,
                          ApplicationEventPublisher events) {
        this.wards = wards;
        this.beds = beds;
        this.facilities = facilities;
        this.events = events;
    }

    @Transactional
    public UUID createWard(CreateWardCommand command) {
        UUID tenantId = requireTenant();
        UUID actor = TenantContext.getActor();
        if (!facilities.exists(command.facilityId())) {
            throw new NotFoundException("Facility", command.facilityId());
        }
        UUID id = UUID.randomUUID();
        wards.save(new Ward(id, tenantId, command.facilityId(), command.departmentId(),
                command.name(), command.wardType()));
        events.publishEvent(new WardCreated(tenantId, actor, id, command.facilityId(), command.wardType().name(),
                Instant.now(), Map.of("facilityId", command.facilityId().toString(),
                        "wardType", command.wardType().name())));
        return id;
    }

    @Transactional
    public UUID createBed(CreateBedCommand command) {
        UUID tenantId = requireTenant();
        UUID actor = TenantContext.getActor();
        Ward ward = wards.findById(command.wardId()).orElseThrow(() -> new NotFoundException("Ward", command.wardId()));
        if (!ward.getFacilityId().equals(command.facilityId())) {
            throw new FacilityMismatchException(command.wardId());
        }
        UUID id = UUID.randomUUID();
        beds.save(new Bed(id, tenantId, ward.getId(), ward.getFacilityId(), command.identifier()));
        events.publishEvent(new BedCreated(tenantId, actor, id, ward.getId(), ward.getFacilityId(),
                Instant.now(), Map.of("wardId", ward.getId().toString(), "identifier", command.identifier())));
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
