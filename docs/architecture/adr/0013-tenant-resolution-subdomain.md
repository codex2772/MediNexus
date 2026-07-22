# ADR-0013: Subdomain/Host-Based Tenant Resolution

## Status
Accepted

## Context
ADR-0012 shipped real JWT auth but left one seam: **login accepted the `tenantId` in the request body**.
That was flagged as the single place where unauthenticated, client-supplied input drove the tenant
scope. It isn't a data-leak (the login lookup is fail-closed to the claimed tenant and still requires
valid credentials), but it's the wrong source of truth: a caller *asserting* which tenant they belong to
is weaker than the tenant being determined by *where the request arrived*.

The constraint: determine the tenant for a request from something the client cannot freely pick, and do
it **before** authentication (login has no token yet), without weakening the RLS model (ADR-0005) or
introducing a broad new data-access path.

## Decision
**Resolve the tenant from the request's host (subdomain), not from the request body.**

- Requests arrive on a per-tenant subdomain — `acme.clinova.in`. A `TenantSlugResolutionFilter` runs
  **before authentication**, extracts the leading label (`acme`) as the tenant **slug**, and resolves it
  to a `tenant_id`. The resolved value lives in a request-scoped holder for the rest of the request.
- **Why the host is trustworthy in production — the routing layer, not the app.** A raw `Host` header
  can technically be forged at the socket level. The actual defense is that production sits behind a
  reverse proxy / ingress that **only routes real, provisioned DNS subdomains** to the app; a request
  with a bogus `Host` for an unprovisioned subdomain never reaches us, and a forged `Host` claiming
  another *provisioned* tenant still can't do anything useful because (a) RLS scopes to whatever tenant
  is resolved and the caller still needs valid credentials / a matching token, and (b) authenticated
  requests are cross-checked (below). So the guarantee is "the edge only admits real subdomains,"
  which is materially stronger than "trust a JSON field," even though the app-level read of the header
  is not itself a cryptographic proof. (Handling `X-Forwarded-Host` from a trusted proxy is a
  deployment detail — see Deployment note.)
- **Login (Step 4):** the `tenantId` field is **removed from the login DTO**. Login uses the
  host-resolved tenant to scope the same RLS-protected user lookup as before — only the *source* of
  tenant identity changed, from client JSON to infrastructure-routed host.
- **Authenticated cross-check (Step 5):** for every request bearing a JWT, the host-resolved tenant
  **must equal the token's `tenant_id` claim** — otherwise **403**. This catches a token from tenant A's
  subdomain being replayed on tenant B's subdomain (e.g. a shared-browser-storage bug). RLS would still
  scope correctly to A, but a mismatch means the token arrived somewhere it shouldn't and is rejected
  outright rather than silently working.

### The one deliberate identity-resolution path outside the tenant-scoped role
Slug→`tenant_id` resolution happens **before any tenant context exists**, so it cannot go through the
normal RLS-scoped application role (`clinova_app`), whose reads are meaningless without a bound tenant.
We make this a **single, minimal, audited exception**:

- A dedicated login role **`clinova_identity`** (non-superuser) can read **only** a
  `tenant_directory` view exposing **exactly two non-sensitive columns — `slug`, `tenant_id`** — and
  **nothing else**: no other columns of `organization`, and no access to `patient`, `app_user`,
  `audit_log`, or any tenant data. The filter uses a separate datasource bound to this role.
- **Why it's safe:** the surface is one read-only mapping of public-ish reference data (a subdomain to
  an opaque id), the role has zero privileges on anything else (proven by a least-privilege test with
  the same rigor as the pool-safety tests), and it performs no writes.
- **Honest framing (flagged):** the `tenant_directory` mapping is *cross-tenant reference data by
  nature* and is not itself under RLS, so strictly this is not "bypassing an RLS policy on a protected
  table." It is the one sanctioned path that reads data **without an established tenant context** — the
  deliberate exception to "all data access goes through the tenant-scoped role." That's the property
  that matters and the one we constrain to a two-column, read-only, dedicated-role surface.

### Local development (Step 7)
Wildcard subdomains aren't available on `localhost`. For **curl/tests**, the caller can just set the
`Host` header (`-H 'Host: acme.clinova.in'`) and the real resolution path runs unchanged. For
**browser** local dev where the Host can't be set freely, an `X-Clinova-Dev-Tenant-Slug` header is
honored as a fallback — but **only** under the `local`/`test` Spring profile and an explicit
`dev-header-fallback` flag. A **fail-fast startup guard** throws if that flag is ever true outside
`local`/`test`, so the shortcut cannot leak into a real deployment. (Chosen over `/etc/hosts` subdomains
because it needs no OS setup and is trivially guardable/testable.)

## Alternatives Considered

**A. Host-header subdomain (chosen).** The tenant is a property of *where the request arrived*, enforced
by the ingress that only routes provisioned subdomains. Clean per-tenant identity for auth, and a
natural home for future per-tenant theming/branding and cookie isolation. Cost: needs wildcard DNS +
TLS (Deployment note) and a tiny pre-auth resolution path.

**B. Path-prefix (`/t/{slug}/...`).** Viable and needs no wildcard DNS. Rejected as the primary because:
the slug becomes part of every URL and can leak into **relative-path / redirect bugs** and cache keys;
it muddies per-tenant browser isolation (same origin for all tenants → shared cookies/storage, exactly
the confusion Step 5 guards against); and it's a worse fit for future per-tenant theming served at the
origin level. Subdomains give clean origin-level separation. Kept in mind as a fallback if wildcard
DNS/TLS ever proves impractical for a segment.

**C. Client-supplied body param (current — retired).** The tenant asserted by the caller in JSON. No
routing guarantee, and it made unauthenticated input the tenant source. **Explicitly removed** by this
ADR.

## Consequences

**Benefits:**
- Tenant identity comes from the routed host, not client-chosen input; the login enumeration/assertion
  seam from ADR-0012 is closed.
- Authenticated cross-check rejects cross-subdomain token replay outright.
- The one context-free read is boxed into a two-column, read-only, dedicated-role path — least
  privilege, provable.
- Origin-level tenant separation sets up per-tenant theming and browser-storage isolation later.

**Tradeoffs / debt we accept:**
- A pre-auth resolution hop + a second datasource (`clinova_identity`) to operate.
- Host trust rests on the **edge** being correctly configured (only provisioned subdomains routed;
  `X-Forwarded-Host` handled from a trusted proxy only). Misconfigured ingress weakens the guarantee —
  this is now an infra responsibility, documented below.
- Local dev needs the guarded dev-header fallback (with a fail-fast guard) since wildcard subdomains
  aren't available on localhost.
- `tenant_directory` is deliberately not RLS-protected (it's cross-tenant reference data) — acceptable
  given its minimal, non-sensitive surface, but noted honestly rather than described as an RLS bypass.

## Deployment note (NOT resolved this session — flagged)
Real rollout needs **wildcard DNS** (`*.clinova.in`) and **wildcard or per-tenant TLS certificates**,
plus ingress rules that (a) route only provisioned subdomains and (b) forward the original host
(`X-Forwarded-Host`) from the trusted proxy only. None of this is built here. **Revisit trigger:
before first real customer onboarding.**

## Revisit When
- **Before first real customer onboarding** — stand up wildcard DNS + TLS + ingress host-routing and
  the `X-Forwarded-Host` trust config (Deployment note).
- A customer segment can't use subdomains (embedded/white-label) — reconsider path-prefix (alternative B)
  for that segment.
- Per-tenant custom domains (`portal.acme-hospital.com`) are required — extend `tenant_directory` to map
  full custom hostnames, not just subdomains.
