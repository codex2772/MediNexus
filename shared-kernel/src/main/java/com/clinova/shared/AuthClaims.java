package com.clinova.shared;

/**
 * Canonical JWT claim names (ADR-0012), shared so the issuer (iam) and the verifier
 * (platform.security) never drift on spelling. Identity + roles only — never authorization outcomes;
 * ownership/ABAC is evaluated per-request, not carried in the token.
 */
public final class AuthClaims {

    private AuthClaims() {
    }

    public static final String TENANT_ID = "tenant_id";
    public static final String FACILITY_IDS = "facility_ids";
    public static final String DEPARTMENT_IDS = "department_ids";
    public static final String ROLES = "roles";
}
