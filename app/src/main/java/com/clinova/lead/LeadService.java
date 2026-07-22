package com.clinova.lead;

import com.clinova.shared.TenantContext;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Lead lifecycle: capture, status change, and recording contact attempts. Every Lead-aggregate write
 * emits an audit event (Step 7) — the contact log is itself an append-only record and is not
 * double-written to the audit log.
 */
@Service
public class LeadService {

    public record CaptureLeadCommand(LeadSource source, String contactName, String contactPhone,
                                     String contactEmail, UUID facilityId, UUID departmentId,
                                     UUID assignedStaffUserId) {
    }

    public record ChangeStatusCommand(UUID leadId, LeadStatus targetStatus, String reason, UUID facilityId) {
    }

    public record LogContactCommand(UUID leadId, ContactChannel channel, String note, UUID facilityId) {
    }

    private final LeadRepository leads;
    private final LeadContactLogRepository contactLogs;
    private final ApplicationEventPublisher events;

    public LeadService(LeadRepository leads, LeadContactLogRepository contactLogs, ApplicationEventPublisher events) {
        this.leads = leads;
        this.contactLogs = contactLogs;
        this.events = events;
    }

    @Transactional
    public UUID capture(CaptureLeadCommand command) {
        UUID tenantId = requireTenant();
        UUID actor = TenantContext.getActor();
        UUID id = UUID.randomUUID();
        leads.save(Lead.capture(id, tenantId, command.source(), command.contactName(),
                command.contactPhone(), command.contactEmail(), command.facilityId(),
                command.departmentId(), command.assignedStaffUserId()));
        events.publishEvent(new LeadCaptured(tenantId, actor, id, command.source().name(), Instant.now(),
                Map.of("source", command.source().name(), "status", "NEW",
                        "facilityId", String.valueOf(command.facilityId()))));
        return id;
    }

    @Transactional
    public void changeStatus(ChangeStatusCommand command) {
        UUID tenantId = requireTenant();
        UUID actor = TenantContext.getActor();
        Lead lead = leads.findById(command.leadId()).orElseThrow(() -> new LeadNotFoundException(command.leadId()));
        requireFacilityMatch(lead, command.facilityId());

        String from = lead.getStatus().name();
        lead.changeStatus(command.targetStatus(), command.reason());
        leads.save(lead);

        events.publishEvent(new LeadStatusChanged(tenantId, actor, lead.getId(), from,
                command.targetStatus().name(), Instant.now(),
                Map.of("from", from, "to", command.targetStatus().name())));
    }

    @Transactional
    public UUID logContact(LogContactCommand command) {
        UUID tenantId = requireTenant();
        UUID actor = TenantContext.getActor();
        Lead lead = leads.findById(command.leadId()).orElseThrow(() -> new LeadNotFoundException(command.leadId()));
        requireFacilityMatch(lead, command.facilityId());

        UUID id = UUID.randomUUID();
        contactLogs.save(new LeadContactLog(id, tenantId, lead.getId(), command.channel(), command.note(), actor));
        return id;
    }

    private void requireFacilityMatch(Lead lead, UUID requestFacility) {
        if (lead.getFacilityId() == null || !lead.getFacilityId().equals(requestFacility)) {
            throw new LeadFacilityMismatchException(lead.getId());
        }
    }

    private static UUID requireTenant() {
        UUID tenantId = TenantContext.getTenant();
        if (tenantId == null) {
            throw new IllegalStateException("No tenant bound to the current request");
        }
        return tenantId;
    }
}
