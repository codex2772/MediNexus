package com.clinova.patient;

import com.clinova.shared.TenantContext;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The vertical slice (Step 4): registers a patient under the caller's tenant (RLS-scoped) and
 * publishes {@link PatientRegistered} in the same transaction. Tenant/actor come from
 * {@link TenantContext}, set by the web filter (or a test).
 */
@Service
public class PatientRegistrationService {

    /** Command input for {@link #register}. */
    public record RegisterPatientCommand(
            String fullName, String phone, String gender, LocalDate dateOfBirth, UUID facilityId) {
    }

    private final PatientRepository patients;
    private final ApplicationEventPublisher events;

    public PatientRegistrationService(PatientRepository patients, ApplicationEventPublisher events) {
        this.patients = patients;
        this.events = events;
    }

    @Transactional
    public Patient register(RegisterPatientCommand command) {
        UUID tenantId = TenantContext.getTenant();
        if (tenantId == null) {
            throw new IllegalStateException("No tenant bound to the current request/transaction");
        }
        UUID actorId = TenantContext.getActor();

        UUID patientId = UUID.randomUUID();
        String mrn = "MRN-" + patientId.toString().substring(0, 8).toUpperCase();

        Patient patient = new Patient(
                patientId, tenantId, mrn, command.fullName(), command.phone(), command.gender(),
                command.dateOfBirth(), command.facilityId(), "online", "active");
        patients.save(patient);

        // Audit snapshot carries NO PII (ADR-0021): name/phone stay encrypted on the patient row (ADR-0020).
        Map<String, Object> snapshot = new HashMap<>();
        snapshot.put("mrn", mrn);
        snapshot.put("gender", command.gender());
        snapshot.put("status", "active");

        events.publishEvent(new PatientRegistered(
                tenantId, actorId, patientId, mrn, Instant.now(), snapshot));

        return patient;
    }
}
