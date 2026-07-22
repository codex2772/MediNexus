package com.clinova.patient;

import com.clinova.crypto.FieldCipher;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read side of the patient CRM slice (ADR-0027): list/search + fetch-one, RLS-scoped to the caller's
 * tenant. Distinct from {@link PatientDirectory}, which is the narrow <em>inter-module</em> lookup
 * surface (contact info / dedupe) — this is the <em>UI</em> read surface, exposed via
 * {@code com.clinova.patient.web.PatientController}.
 *
 * <p><b>Known limits (flagged, ADR-0027 Step 9):</b> the list is capped at 200 and unpaginated, and
 * {@link #search} matches phone by exact blind index only — name is encrypted at rest and cannot be
 * SQL-searched, so name filtering is done client-side over the returned page until a read model exists.
 */
@Service
public class PatientQueryService {

    /** Demographic view of a patient for list rows and the detail screen (Patient is clinical-minimal). */
    public record PatientView(
            UUID id, String mrn, String fullName, String phone, String gender,
            LocalDate dateOfBirth, UUID facilityId, String status, Instant createdAt) {

        static PatientView from(Patient p) {
            return new PatientView(p.getId(), p.getMrn(), p.getFullName(), p.getPhone(), p.getGender(),
                    p.getDateOfBirth(), p.getFacilityId(), p.getStatus(), p.getCreatedAt());
        }
    }

    private final PatientRepository patients;
    private final FieldCipher fieldCipher;

    public PatientQueryService(PatientRepository patients, FieldCipher fieldCipher) {
        this.patients = patients;
        this.fieldCipher = fieldCipher;
    }

    /**
     * List patients for the current tenant, newest first. If {@code phone} is a non-blank exact number,
     * narrows to that phone via the blind index; otherwise returns the most recent 200.
     */
    @Transactional(readOnly = true)
    public List<PatientView> search(String phone) {
        List<Patient> rows = (phone != null && !phone.isBlank())
                ? patients.findByPhoneBidxOrderByCreatedAtDesc(fieldCipher.blindIndex(phone.trim()))
                : patients.findTop200ByOrderByCreatedAtDesc();
        return rows.stream().map(PatientView::from).toList();
    }

    @Transactional(readOnly = true)
    public Optional<PatientView> findById(UUID id) {
        return patients.findById(id).map(PatientView::from);
    }
}
