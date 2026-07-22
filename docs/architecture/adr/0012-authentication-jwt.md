# ADR-0012: Authentication — JWT Issuance and Verification

## Status
Accepted

## Context
The spine (previous work) bound tenant/actor identity from `X-Clinova-Tenant` / `X-Clinova-User`
**headers** as an explicit stand-in for real auth — anyone could claim any tenant. We now need real
authentication: a caller proves who they are, and the tenant/user/roles that drive RLS (ADR-0005) and
authorization come from a **verified** token, not a trusted header.

Constraints that shape the choice:
- **Pre-PMF, small team.** We need real auth now, not an identity platform. Over-investing in protocol
  machinery before the product is validated is the ADR-0001 mistake in a new place.
- **Enterprise is the expansion path.** Multi-branch chains and hospitals will eventually demand SSO
  federation (SAML/OIDC against their IdP). Whatever we build must not have to be torn out to get there.
- **RLS already exists and must not change.** The tenant-context binding mechanism (`set_config` per
  connection, ADR-0005) is proven; only the *source of truth* for identity changes — from headers to
  verified JWT claims. This ADR does not touch RLS enforcement.
- **Two sides, deliberately separable.** *Issuance* (who validates credentials and mints tokens) and
  *verification* (the resource server that trusts tokens) are different concerns with different
  lifecycles — verification must be swappable to an external issuer later without a rewrite.

## Decision
**Self-issued JWTs now, verified via a standard OAuth2 Resource Server — issuer and resource-server
sides decoupled.**

- **Issuance:** a minimal `/api/auth/login` endpoint validates credentials and mints a **signed
  (RS256) JWT** using Spring Security's `JwtEncoder` (Nimbus) with a local RSA key. Short-lived
  (default 1h). This is the "lightweight self-issued JWT" option — no authorization-code flows, no
  client registry, no consent screens.
- **Verification (decoupled):** the API is a **Spring Security OAuth2 Resource Server**. A `JwtDecoder`
  validates signature + expiry + issuer on every request. Today the decoder is built from our own RSA
  public key; the bean is `@ConditionalOnMissingBean`, so pointing at an external IdP later is a
  **configuration change** — set `spring.security.oauth2.resourceserver.jwt.issuer-uri=<idp>` and
  Spring Boot auto-configures a JWKS-backed decoder that supersedes ours. The rest of the app
  (RBAC/ABAC, the tenant-context filter, controllers) reads claims from a `Jwt` and is **agnostic to
  who issued it**. No resource-server code changes to federate.
- **Binding to RLS is unchanged:** a filter runs *after* token validation, reads the `tenant_id`/subject
  claims from the verified `Jwt`, and populates `TenantContext` — the exact same object the ADR-0005
  `set_config` mechanism already consumes. Only the claim source changed.
- **MFA and enterprise SSO are explicitly deferred** (see Revisit) — not built in this slice.

### Claim design (Step 2): identity + roles, not authorization outcomes
The token carries **who the caller is and what roles they hold** — never per-resource decisions:

| Claim | Meaning |
|-------|---------|
| `sub` | user id |
| `tenant_id` | organization id (drives RLS) |
| `facility_ids` | facilities the user is assigned to |
| `department_ids` | departments the user is assigned to |
| `roles` | the user's roles (e.g. `Receptionist`) → mapped to `ROLE_*` authorities |

This is the **RBAC** half (§7): roles travel in the token. The **ABAC** half —
facility/department **ownership** relative to the specific resource being accessed — is **not** a claim.
Ownership is contextual per request (it depends on the target resource, which the token can't know at
issue time), so it is evaluated at authorization time against the actual resource. Putting an
authorization *outcome* in the token would bake a decision made at login into every later request and
break the moment the resource or the user's scope changes.

## Alternatives Considered

**A. Spring Authorization Server (full OAuth2/OIDC issuer).**
Rejected for now. It's the "right" long-term issuer if we ever host third-party OAuth clients or become
an OIDC provider, and it positions well for federation. But it brings authorization-code/PKCE flows,
client registration, consent, and token/JWKS endpoints we don't need pre-PMF — protocol surface and
operational weight to solve problems we don't have. Crucially, our decoupling makes this a *future
issuer swap*, not a now-or-never call: because the resource server trusts any correctly-signed,
correctly-issued JWT, we can graduate the *issuer* to Spring Authorization Server later without
touching the API.

**B. Lightweight self-issued JWT (chosen).**
A login endpoint validates credentials and signs a token with Nimbus/Spring `JwtEncoder`. Minimal
protocol overhead, ships now, and — paired with a standard resource server — keeps verification
standards-based and swappable. The one honest cost is that we run key material and (for now) can't do
third-party OAuth flows; both are acceptable and reversible. **Wins** on time-to-value without
painting us into a corner.

**C. External IdP now (Keycloak / Auth0 / Cognito).**
Rejected for now. It gives real OIDC + MFA + SSO out of the box, but it's a new external dependency
(self-hosted ops for Keycloak, or per-MAU cost + vendor lock for Auth0/Cognito) taken on *before* the
product is validated, plus an integration and data-ownership story to work through. Because we build
the resource server to standard OIDC verification, adopting one of these later is the config change in
the Decision — so we get the option value without paying now.

## Consequences

**Benefits:**
- Real auth now, small footprint; headers are no longer trusted for identity.
- **Issuer/resource-server decoupling is explicit and load-bearing:** federating to enterprise SSO is a
  configuration change (`issuer-uri`/`jwk-set-uri`), not a rearchitecture. The whole app reads a `Jwt`,
  not our issuer.
- RLS is untouched — identity source changed, enforcement mechanism (ADR-0005) did not.
- Clean RBAC/ABAC split: roles in the token; ownership evaluated per-request against the resource.

**Tradeoffs / debt we accept:**
- **We hold signing key material.** The slice generates an ephemeral RSA keypair at startup (tokens
  don't survive a restart) — fine for dev/the slice; production must load keys from a secret manager
  and support rotation (a JWKS endpoint). Flagged, not built.
- **No refresh tokens / logout / password reset / registration** — login issues a short-lived access
  token and that's it. Re-login on expiry.
- Stateless bearer tokens can't be revoked before expiry; short TTL is the mitigation until we add a
  revocation/introspection story (or move to an IdP).
- Self-issued means no third-party OAuth client support until option A/C.

## Revisit When
- **Enterprise SSO / federation** is required by a deal — set `issuer-uri` to the customer's IdP (config
  change per the Decision), or stand up Spring Authorization Server / an external IdP as the issuer.
- **MFA** is required (regulatory or enterprise) — add it at the issuer (TOTP/WebAuthn step-up); the
  resource server is unaffected. *Deferred now, on purpose.*
- Token **revocation** or **refresh-token** semantics become necessary (long sessions, forced logout)
  — introduce refresh tokens + a revocation list or token introspection.
- Key management needs rotation/HSM — move signing keys to a secret manager + JWKS with rotation.
