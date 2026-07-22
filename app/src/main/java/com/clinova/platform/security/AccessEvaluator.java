package com.clinova.platform.security;

import com.clinova.shared.AuthClaims;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

/**
 * Reusable authorization component (bean name {@code access}) referenced from {@code @PreAuthorize}
 * SpEL. This is the <b>ABAC</b> half of §7 (the RBAC half — roles — is enforced by
 * {@code hasRole(...)} against token authorities). Ownership/scope is evaluated per-request against
 * the resource being acted on, NOT read as an authorization outcome from the token (ADR-0012).
 *
 * <p>Deliberately generic — new modules call {@link #canActInFacility} rather than reinventing
 * facility/role logic. Where a check needs the target resource's own attributes (e.g. the facility of
 * an <em>existing</em> patient), the owning module's service loads the resource and calls these same
 * predicates.
 */
@Component("access")
public class AccessEvaluator {

    private static final String ORG_ADMIN = "ROLE_ORGADMIN";

    /** RBAC (has a patient-registering role) + ABAC (may act in the target facility). */
    public boolean canRegisterPatient(UUID facilityId) {
        return hasAnyRole("ROLE_RECEPTIONIST", "ROLE_DOCTOR", ORG_ADMIN) && canActInFacility(facilityId);
    }

    /**
     * RBAC — look up / list patients (the read side of the CRM slice, ADR-0027 UI). Patient identity is
     * front-desk + clinical: RECEPTIONIST/DOCTOR/NURSE/ORGADMIN. Role-only (no facility argument) because
     * the list is already tenant-scoped by RLS; per-facility list filtering is a backend follow-up.
     * Deliberately excludes PHARMACIST/LAB_TECHNICIAN here — broadening patient lookup to them is a flagged
     * follow-up, not a silent grant. Demonstrates a real read-without-write boundary: a NURSE may view but
     * not {@link #canRegisterPatient register}.
     */
    public boolean canViewPatients() {
        return hasAnyRole("ROLE_RECEPTIONIST", "ROLE_DOCTOR", "ROLE_NURSE", ORG_ADMIN);
    }

    /** RBAC (front-desk/clinical staff) + ABAC — book an appointment in the target facility (ADR-0014). */
    public boolean canBookAppointment(UUID facilityId) {
        return hasAnyRole("ROLE_RECEPTIONIST", "ROLE_DOCTOR", ORG_ADMIN) && canActInFacility(facilityId);
    }

    /**
     * RBAC — view the appointment book / a provider's availability (the read side of the scheduling slice,
     * ADR-0027 UI). Front-desk + clinical: RECEPTIONIST/DOCTOR/NURSE/ORGADMIN. Role-only (RLS scopes the
     * read to the tenant; per-facility filtering is a follow-up). Same read-without-write boundary as
     * patients: a NURSE may view the schedule but not {@link #canBookAppointment book}.
     */
    public boolean canViewSchedule() {
        return hasAnyRole("ROLE_RECEPTIONIST", "ROLE_DOCTOR", "ROLE_NURSE", ORG_ADMIN);
    }

    /** RBAC + ABAC — open/manage availability slots in the target facility. */
    public boolean canManageSchedule(UUID facilityId) {
        return hasAnyRole("ROLE_RECEPTIONIST", "ROLE_DOCTOR", ORG_ADMIN) && canActInFacility(facilityId);
    }

    /**
     * RBAC + ABAC — manage leads in the target facility (ADR-0015). Front-desk/growth function:
     * RECEPTIONIST and ORGADMIN, deliberately NOT DOCTOR (leads aren't a clinical concern). No separate
     * GROWTH role yet — it would carry identical permissions in v1; add it only when growth staff need a
     * distinct boundary (e.g. leads-but-not-clinical/billing).
     */
    public boolean canManageLead(UUID facilityId) {
        return hasAnyRole("ROLE_RECEPTIONIST", ORG_ADMIN) && canActInFacility(facilityId);
    }

    /**
     * RBAC + ABAC — capture/withdraw a subject's consent (ADR-0019). Front-desk/growth function, same
     * roles as {@code canManageLead} (RECEPTIONIST/ORGADMIN, not DOCTOR). Consent itself is tenant-level;
     * the facility is the staff member's acting scope, checked here the same way as every other action.
     */
    public boolean canManageConsent(UUID facilityId) {
        return hasAnyRole("ROLE_RECEPTIONIST", ORG_ADMIN) && canActInFacility(facilityId);
    }

    /**
     * Clinical write — completing an Encounter (ADR-0016). DOCTOR only: documenting/signing a clinical
     * record is a clinician's act. Not RECEPTIONIST (front-desk) and not ORGADMIN (admins administer, they
     * don't practise medicine). A genuine clinical boundary, not ceremony.
     */
    public boolean canWriteEncounter(UUID facilityId) {
        return hasAnyRole("ROLE_DOCTOR") && canActInFacility(facilityId);
    }

    /**
     * Clinical read — viewing a patient's decrypted clinical record (ADR-0020 §5), which emits a
     * read-audit. DOCTOR only, same as writing: reading clinical notes/diagnosis/prescription is a
     * clinician's act, not front-desk or admin.
     */
    public boolean canViewClinicalRecord(UUID facilityId) {
        return hasAnyRole("ROLE_DOCTOR") && canActInFacility(facilityId);
    }

    /**
     * Financial operations — invoices and payments (ADR-0016). RECEPTIONIST/ORGADMIN (front-desk/finance),
     * deliberately NOT DOCTOR: a clinical role has no business managing billing. Same reasoning as
     * canManageLead — a real clinical/financial separation, no new role needed.
     */
    public boolean canManageBilling(UUID facilityId) {
        return hasAnyRole("ROLE_RECEPTIONIST", ORG_ADMIN) && canActInFacility(facilityId);
    }

    /** IPD ward/bed setup (ADR-0023) — physical infrastructure, like facility registration: ORGADMIN only. */
    public boolean canManageWards(UUID facilityId) {
        return hasAnyRole(ORG_ADMIN) && canActInFacility(facilityId);
    }

    /**
     * IPD occupancy — admit/transfer/discharge (ADR-0023). NURSE or ORGADMIN. A <b>NURSE role is added</b>
     * here (unlike the deferred GROWTH role of ADR-0015): inpatient bed management is a genuinely distinct
     * ward/nursing floor function — not OPD front-desk (RECEPTIONIST) and not clinical documentation
     * (DOCTOR) — so it warrants its own boundary. The admission separately <em>records</em> an admitting
     * doctor (clinical responsibility) as a reference; this is who <em>processes</em> the ward operation.
     */
    public boolean canManageAdmission(UUID facilityId) {
        return hasAnyRole("ROLE_NURSE", ORG_ADMIN) && canActInFacility(facilityId);
    }

    /**
     * Pharmacy — catalog/stock-in and dispensing (ADR-0025). A <b>PHARMACIST role is added</b> here (the
     * same reasoning as the NURSE role of ADR-0023, not the deferred GROWTH role of ADR-0015): dispensing is
     * a genuinely distinct <em>licensed</em> function — not front-desk (RECEPTIONIST), not clinical
     * documentation (DOCTOR), not ward nursing (NURSE) — so it warrants its own boundary. ORGADMIN retained
     * for setup/oversight. Deliberately NOT DOCTOR: prescribing (the encounter) and dispensing (the pharmacy)
     * are a real separation-of-duties boundary, not ceremony.
     */
    public boolean canManagePharmacy(UUID facilityId) {
        return hasAnyRole("ROLE_PHARMACIST", ORG_ADMIN) && canActInFacility(facilityId);
    }

    /**
     * Lab ordering (ADR-0026) — raising a diagnostic test order. DOCTOR only, exactly like
     * {@link #canWriteEncounter}: ordering a test is a clinical act with clinical authority behind it, not
     * front-desk or bench work. This is the "order" half of the order/fulfil separation of duties.
     */
    public boolean canOrderLab(UUID facilityId) {
        return hasAnyRole("ROLE_DOCTOR") && canActInFacility(facilityId);
    }

    /**
     * Lab fulfilment + catalog (ADR-0026) — sample collection, result entry, reporting, and the test catalog.
     * A <b>LAB_TECHNICIAN role is added</b> here (the same reasoning as NURSE/ADR-0023 and PHARMACIST/ADR-0025,
     * not the deferred GROWTH role): running the bench is a genuinely distinct <em>licensed</em> laboratory
     * function — not clinical documentation (DOCTOR), not dispensing (PHARMACIST), not ward nursing (NURSE).
     * This is the "fulfil" half: the technician who processes an order deliberately cannot order it or write
     * clinical records. ORGADMIN retained for setup/oversight.
     */
    public boolean canManageLabFulfilment(UUID facilityId) {
        return hasAnyRole("ROLE_LAB_TECHNICIAN", ORG_ADMIN) && canActInFacility(facilityId);
    }

    /**
     * Viewing a decrypted lab result (ADR-0026 §2) — a clinical read that emits a read-audit (ADR-0020 §5),
     * because lab results are exactly that category. The ordering clinician needs the result back, and the
     * technician who ran it has a legitimate view — DOCTOR/LAB_TECHNICIAN/ORGADMIN. The audit records who looked.
     */
    public boolean canViewLabResult(UUID facilityId) {
        return hasAnyRole("ROLE_DOCTOR", "ROLE_LAB_TECHNICIAN", ORG_ADMIN) && canActInFacility(facilityId);
    }

    /** Org-admins act anywhere; others only within their assigned facilities. Null facility = org-level, allowed. */
    public boolean canActInFacility(UUID facilityId) {
        if (hasAnyRole(ORG_ADMIN)) {
            return true;
        }
        if (facilityId == null) {
            return true;
        }
        return assignedFacilityIds().contains(facilityId.toString());
    }

    private boolean hasAnyRole(String... roles) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null) {
            return false;
        }
        Set<String> granted = auth.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toSet());
        for (String role : roles) {
            if (granted.contains(role)) {
                return true;
            }
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    private List<String> assignedFacilityIds() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth instanceof JwtAuthenticationToken jwtAuth) {
            Jwt jwt = jwtAuth.getToken();
            Object claim = jwt.getClaim(AuthClaims.FACILITY_IDS);
            if (claim instanceof List<?> list) {
                return list.stream().map(Object::toString).toList();
            }
        }
        return List.of();
    }
}
