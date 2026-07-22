package com.clinova.lead;

import com.clinova.patient.PatientDirectory;
import com.clinova.patient.PatientRegistrationService;
import com.clinova.patient.PatientRegistrationService.RegisterPatientCommand;
import com.clinova.shared.TenantContext;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Converts a lead into a Patient (ADR-0015). Dependency is one-way: this calls Patient's PUBLIC API
 * ({@link PatientDirectory} to dedupe, {@link PatientRegistrationService} to create) — reusing patient
 * creation, not reimplementing it. Patient knows nothing of Lead.
 *
 * <p>Dedupe is deliberately simple: exact phone match within the tenant (ADR-0015). Everything runs in
 * one transaction, so a failed patient creation rolls back the conversion; an optimistic-lock loss on
 * the lead (concurrent convert) rolls back a duplicate patient and returns 409.
 */
@Service
public class LeadConversionService {

    public record ConvertLeadCommand(UUID leadId, UUID facilityId) {
    }

    private final LeadRepository leads;
    private final PatientDirectory patientDirectory;
    private final PatientRegistrationService patientRegistration;
    private final ApplicationEventPublisher events;

    public LeadConversionService(LeadRepository leads, PatientDirectory patientDirectory,
                                 PatientRegistrationService patientRegistration, ApplicationEventPublisher events) {
        this.leads = leads;
        this.patientDirectory = patientDirectory;
        this.patientRegistration = patientRegistration;
        this.events = events;
    }

    /** @return the linked-or-created patient id. */
    @Transactional
    public UUID convert(ConvertLeadCommand command) {
        UUID tenantId = TenantContext.getTenant();
        if (tenantId == null) {
            throw new IllegalStateException("No tenant bound to the current request");
        }
        UUID actor = TenantContext.getActor();

        Lead lead = leads.findById(command.leadId()).orElseThrow(() -> new LeadNotFoundException(command.leadId()));
        if (lead.getFacilityId() == null || !lead.getFacilityId().equals(command.facilityId())) {
            throw new LeadFacilityMismatchException(lead.getId());
        }

        // v1 dedupe: exact phone match within tenant (RLS-scoped). See ADR-0015 for the stated limitation.
        Optional<UUID> existing = patientDirectory.findPatientIdByPhone(lead.getContactPhone());
        boolean createdNewPatient;
        UUID patientId;
        if (existing.isPresent()) {
            patientId = existing.get();
            createdNewPatient = false;
        } else {
            patientId = patientRegistration.register(new RegisterPatientCommand(
                    lead.getContactName(), lead.getContactPhone(), null, null, lead.getFacilityId())).getId();
            createdNewPatient = true;
        }

        lead.convert(patientId);
        try {
            leads.saveAndFlush(lead); // surface a concurrent-convert race here (and roll back any duplicate patient)
        } catch (OptimisticLockingFailureException e) {
            throw new LeadConflictException("Lead conversion lost a concurrent race");
        }

        events.publishEvent(new LeadConverted(tenantId, actor, lead.getId(), patientId, createdNewPatient,
                Instant.now(), Map.of("patientId", patientId.toString(), "createdNewPatient", createdNewPatient)));
        return patientId;
    }
}
