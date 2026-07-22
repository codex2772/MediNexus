package com.clinova.patient;

import com.clinova.crypto.FieldCipher;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Patient's public lookup API (part of the patient module's exposed surface). Lets other modules — e.g.
 * Lead conversion (ADR-0015) — resolve an existing patient without reaching into patient internals.
 * Patient stays clinical-minimal; this is a query, not new scope.
 */
@Service
public class PatientDirectory {

    /** Minimal contact snapshot for messaging (ADR-0018): name + number (consent checked separately). RLS-scoped. */
    public record PatientContactInfo(UUID patientId, String fullName, String phone) {
    }

    private final PatientRepository patients;
    private final FieldCipher fieldCipher;

    public PatientDirectory(PatientRepository patients, FieldCipher fieldCipher) {
        this.patients = patients;
        this.fieldCipher = fieldCipher;
    }

    /** Contact snapshot used by the appointment-reminder poller to render + consent-gate a send. */
    @Transactional(readOnly = true)
    public Optional<PatientContactInfo> findContactInfo(UUID patientId) {
        return patients.findById(patientId).map(p -> new PatientContactInfo(
                p.getId(), p.getFullName(), p.getPhone()));
    }

    /**
     * Exact phone match within the current tenant (RLS-scoped). Searches via the blind index (ADR-0020 §4)
     * since the stored phone is non-deterministically encrypted. Empty for blank/absent phone.
     */
    @Transactional(readOnly = true)
    public Optional<UUID> findPatientIdByPhone(String phone) {
        if (phone == null || phone.isBlank()) {
            return Optional.empty();
        }
        return patients.findFirstByPhoneBidx(fieldCipher.blindIndex(phone)).map(Patient::getId);
    }

    /** Patient's name — used by billing to snapshot the tax-invoice recipient (ADR-0017). RLS-scoped. */
    @Transactional(readOnly = true)
    public Optional<String> findPatientName(UUID patientId) {
        return patients.findById(patientId).map(Patient::getFullName);
    }
}
