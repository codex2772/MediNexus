package com.clinova.patient.web;

import com.clinova.patient.Patient;
import com.clinova.patient.PatientQueryService;
import com.clinova.patient.PatientQueryService.PatientView;
import com.clinova.patient.PatientRegistrationService;
import com.clinova.patient.PatientRegistrationService.RegisterPatientCommand;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Patient endpoints — the API surface of the CRM vertical slice. {@code POST} registers (Step 4 of the
 * spine); {@code GET} list + detail (added for the frontend slice, ADR-0027) drive the receptionist's
 * register → find → open workflow. All are RLS-scoped to the caller's tenant and RBAC/ABAC-gated.
 */
@RestController
@RequestMapping("/api/patients")
public class PatientController {

    public record RegisterPatientRequest(
            @NotBlank String fullName, String phone, String gender, LocalDate dateOfBirth, UUID facilityId) {
    }

    public record PatientResponse(UUID id, UUID tenantId, String mrn, String fullName, String status) {
        static PatientResponse from(Patient p) {
            return new PatientResponse(p.getId(), p.getTenantId(), p.getMrn(), p.getFullName(), p.getStatus());
        }
    }

    /** Demographic row/detail shape returned by the read endpoints (mirrors {@link PatientView}). */
    public record PatientSummaryResponse(
            UUID id, String mrn, String fullName, String phone, String gender,
            LocalDate dateOfBirth, UUID facilityId, String status, Instant createdAt) {
        static PatientSummaryResponse from(PatientView v) {
            return new PatientSummaryResponse(v.id(), v.mrn(), v.fullName(), v.phone(), v.gender(),
                    v.dateOfBirth(), v.facilityId(), v.status(), v.createdAt());
        }
    }

    private final PatientRegistrationService registration;
    private final PatientQueryService query;

    public PatientController(PatientRegistrationService registration, PatientQueryService query) {
        this.registration = registration;
        this.query = query;
    }

    // RBAC (patient-registering role) + ABAC (may act in the target facility) — the `access` bean
    // evaluates ownership per-request against the resource, not from a token claim (ADR-0012 / §7).
    @PreAuthorize("@access.canRegisterPatient(#request.facilityId())")
    @PostMapping
    public ResponseEntity<PatientResponse> register(@Valid @RequestBody RegisterPatientRequest request) {
        Patient patient = registration.register(new RegisterPatientCommand(
                request.fullName(), request.phone(), request.gender(),
                request.dateOfBirth(), request.facilityId()));
        return ResponseEntity.status(HttpStatus.CREATED).body(PatientResponse.from(patient));
    }

    /** List/search patients for the caller's tenant. {@code phone} (optional) is an exact-match filter. */
    @PreAuthorize("@access.canViewPatients()")
    @GetMapping
    public List<PatientSummaryResponse> list(@RequestParam(name = "phone", required = false) String phone) {
        return query.search(phone).stream().map(PatientSummaryResponse::from).toList();
    }

    /** Fetch one patient by id (404 if not in the caller's tenant — RLS-scoped). */
    @PreAuthorize("@access.canViewPatients()")
    @GetMapping("/{id}")
    public ResponseEntity<PatientSummaryResponse> get(@PathVariable UUID id) {
        return query.findById(id)
                .map(PatientSummaryResponse::from)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
