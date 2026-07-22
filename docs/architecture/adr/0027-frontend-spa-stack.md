# ADR-0027: Frontend SPA Stack — React + TypeScript, OpenAPI-generated client

## Status
Accepted

## Context
ADR-0009 decided the *shape* of the web client — a **React SPA** consuming the **Spring edge** through an
**OpenAPI-generated typed client** (the BFF folded into Spring; type safety via codegen, not shared
source). It did not pin the concrete libraries, and no frontend existed (`PRE_LAUNCH_BLOCKERS.md` B6:
"the frontend does not exist"). This ADR records the stack actually chosen while standing up the
frontend **foundation + one proven vertical slice** (patient registration → search → detail), the
frontend analogue of the platform spine: prove the hard cross-cutting pieces end-to-end through one real
workflow before any breadth.

The primary user (ADR-0009) is a **clinic front desk / doctor on desktop or tablet during clinic hours**
— an authenticated, interaction-heavy, data-dense internal tool, not a public SEO surface. That, plus
the existing backend (real JWT auth ADR-0012, subdomain tenant resolution ADR-0013, RBAC/ABAC, RLS,
meaningful 400/401/403/409 responses), shapes every choice below.

## Decision

### 1. React 18 + TypeScript + Vite
Per ADR-0009 (React + TS is settled). **Vite** as the build/dev tool for fast HMR and a simple, standard
SPA toolchain. No SSR framework — ADR-0009 explicitly reserves SSR for a *separate* future public
surface; this internal tool is a pure client-rendered SPA.

### 2. The API client is GENERATED from the backend's OpenAPI spec — the contract
This is the load-bearing ADR-0009 decision, made concrete:
- **Backend:** `springdoc-openapi` now serves the spec at **`/v3/api-docs`** (added this session — it did
  not exist; that was the first thing surfaced, per Step 2/Step 9). A global `bearer-jwt` security scheme
  is declared (ADR-0012). Swagger UI is at `/swagger-ui.html`.
- **Client generation:** **`openapi-typescript`** generates `src/api/schema.d.ts` (pure types, zero
  runtime) from that spec (`npm run generate:api`). A tiny typed **`openapi-fetch`** client consumes
  those types. The frontend **never hand-writes a DTO** the backend already defines; a spec/endpoint
  change that breaks the client is caught at **build time** (`tsc`).
- **Rejected `openapi-generator` (Java/class-based generator):** heavier output and a JVM tool in the
  frontend build; `openapi-typescript` + `openapi-fetch` gives full end-to-end typing with a near-zero
  runtime and pairs cleanly with the data layer below. Both were named as options in ADR-0009; this is
  the lean choice.

### 3. Server state: TanStack Query (React Query)
Data fetching, caching, dedup, and — decisively — **loading/error as first-class states** (Step 5) live
in **TanStack Query**. Reads are `useQuery`, writes are `useMutation`; a mutation invalidates the query
keys it affects. Retries are suppressed for real client errors (4xx) so a 401/403/409 surfaces its state
immediately instead of being retried. Chosen over hand-rolled `useEffect` fetching (re-implements
caching/error handling badly) and over a global store like Redux for server data (server cache is not
client state; Query models it correctly). No separate global client-state library is needed at this
size — React context (auth) suffices.

### 4. Routing: React Router v6 (data router)
`createBrowserRouter` with a nested **protected shell**: a `ProtectedRoute` gate wraps the `AppShell`
(sidebar + topbar) which wraps the feature pages. Unauthenticated users are redirected to `/login` with
the attempted path remembered. New modules add their pages as children of the shell — the established
shape.

### 5. Styling: CSS custom-property design tokens + CSS Modules
A single token file (`src/styles/tokens.css`) is the source of visual truth — palette, type scale,
spacing, shadows — so every screen inherits one design language (per the frontend-design skill,
established once). Component styles are **CSS Modules** (scoped, no cascade surprises). **No utility-CSS
framework** (Tailwind) or component kit (MUI): a clinical instrument wants a bespoke, restrained visual
identity, and a framework's defaults pull toward a templated look. Fonts (**IBM Plex Sans** for UI,
**IBM Plex Mono** for all identifiers/clinical data — the product's signature) are self-hosted via
`@fontsource` (bundled, no runtime network).

### 6. Auth + tenant context (the hardest cross-cutting piece — ADR-0012/0013)
- **Login** posts to `/api/auth/login`; the returned **RS256 JWT** is held in memory + `sessionStorage`
  (survives a tab reload, not tab close; never `localStorage` — narrower XSS blast radius). Claims are
  decoded **read-only for UI purposes** (whose name, which actions) — the backend re-verifies and
  enforces on every request; the client never trusts them for authorization.
- **The token is attached** to every request by one client middleware, which also **ends the session on
  any 401** (clears the token → redirect to `/login`; no silent failure — a silent failure on a patient
  record is worse than a loud one).
- **Tenant (ADR-0013):** in production the SPA is served from `<slug>.clinova.in` and the backend
  resolves tenant from the routed **Host** — the browser sends nothing extra. On localhost (no wildcard
  subdomains) the client sends the **guarded `X-Clinova-Dev-Tenant-Slug` header** — the *existing*
  sanctioned dev fallback (honored only under the backend's `local`/`test` profile; `DevTenantFallback`
  `Guard` refuses to boot otherwise). No new tenant mechanism was invented. Locally the **Vite dev
  proxy** forwards `/api` + `/v3/api-docs` to the Spring edge (same-origin, no CORS).

### 7. Structure for growth
`src/{api,auth,tenant,components,features,lib}`. Cross-cutting infra (generated client, auth, tenant,
shared components, app shell) is built once; each module is a `features/<module>/` folder with its pages
and a `use<Module>.ts` hook file (queries + mutations over the typed client). "Add the scheduling
screens" is now a known shape: generate types, add `features/scheduling/`, register routes under the
shell — the frontend echo of "add the next backend module."

## Consequences

**Benefits:**
- End-to-end type safety Java→TS via the spec; client/server drift caught at build time (ADR-0009 upheld
  without shared source).
- Error states (400 field errors, 401 expiry, 403 RBAC/ABAC, 409 conflict) are first-class and rendered
  where they belong — trustworthy for healthcare users (Step 5).
- One place for design language, one place for auth/tenant/401 handling, one shape for new modules.
- Lean runtime (≈92 KB gz JS for the foundation + slice), fast dev loop.

**Tradeoffs / debt accepted:**
- **Token in `sessionStorage`** is an XSS-exposed bearer with no refresh/rotation/logout-revocation —
  matches ADR-0012's deferred auth backlog (refresh tokens, httpOnly-cookie sessions are the hardening).
- **Client generation is a build step + spec-accuracy discipline** (ADR-0009 named this cost). The
  generated `schema.d.ts` is committed and regenerated on backend contract change.
- **`/v3/api-docs` + Swagger UI are public in dev** so the client build can pull the spec — **production
  must disable/secure them** (`springdoc.*` off, or an authenticated matcher). Flagged (B-bucket).
- Only the **patient slice** is built; every other module's screens and the **WhatsApp bot client** (a
  first-class peer client, ADR-0009/B6) remain deferred.

## Backend follow-ups surfaced (Step 9 — flagged, not hacked around in the frontend)
- **Patient read endpoints are new and minimal.** `GET /api/patients` (+ `GET /api/patients/{id}`) were
  added to serve the UI (only `POST` existed). The list is **capped at 200 and unpaginated** — real
  pagination is a backend follow-up. And because patient **names are encrypted at rest** (ADR-0020) they
  cannot be SQL-searched: server-side search is **exact-phone only** (via the blind index); name search
  is a client-side filter over the returned page until a **CQRS read model** (ADR-0007) or searchable
  encryption exists. Recorded in `PRE_LAUNCH_BLOCKERS.md`.
- **No `/me` profile endpoint.** The JWT carries roles + ids but no display name/email, so the UI shows
  the role + a short id. A profile endpoint (or a name claim) is a small follow-up.

## Validation update — Scheduling (module #2, the pattern's first real test)

The scheduling slice (availability day view + booking + patient-detail wiring) was built on these
conventions to check they generalize past the founding module. **They held** — `features/scheduling/` +
`useScheduling.ts` (identical shape to `usePatients.ts`), routes under the shell, generated types, typed
client — and the frontend typechecked on the first try. What the second module taught:

- **The shared-primitive set grew, as designed.** A schedule is time-oriented, not tabular, so `DataTable`
  did **not** fit — a purpose-built **`DaySchedule`** (a tone-keyed day timeline, generic over a
  `ScheduleSlot`) was added to `components/`, alongside a **`Modal`** (booking dialog) and a `size` on
  `Button`. The convention "reach for a new shared component → add it to the shared set deliberately" is
  what let module #2 add three reusable pieces the third module inherits, rather than one-offs.
- **Cross-feature reuse works — with a coupling caveat (flagged).** Booking reuses the patients feature
  (a new `PatientPicker` wrapping last slice's `usePatientList`; `usePatient` for booked-slot names), and
  the patient detail reuses scheduling (`usePatientAppointments`, `useProviders`). So `features/patients`
  and `features/scheduling` now **import each other**. It's clean at this size (React resolves the
  references lazily; no runtime cycle), but feature↔feature coupling is a smell if it spreads — the
  correction for module #3+ is to lift genuinely shared domain components (like `PatientPicker`) into a
  neutral location rather than let every feature reach into every other.
- **One convention refinement.** The patient controllers defined response records separate from the
  service query DTOs (`PatientSummaryResponse.from(PatientView)`); scheduling returns the query records
  (`ProviderView`/`SlotView`) **directly** as the API type — the duplication added nothing for these plain
  value objects. Third module: skip the parallel response record unless the API shape must diverge from
  the service DTO.
- **The 409 conflict is the module's signature UI state** (see §Consequences / booking): the optimistic-
  lock loser (ADR-0014) becomes a recoverable "slot was just taken" with the day auto-refreshed — the UI
  half of the backend's proven no-double-booking, verified in-browser by racing a real concurrent booking.

## Revisit When
- A **public patient portal / marketing site** is prioritized → a separate SSR surface (ADR-0009), not
  this SPA.
- **Frontend velocity is bottlenecked on the Spring-owned edge** → reconsider a thin frontend-owned BFF
  (ADR-0009 Revisit).
- **Client state outgrows React context** (offline, optimistic-heavy flows) → add a dedicated client
  store; server cache stays in TanStack Query.
- **Auth hardening lands** (ADR-0012 Revisit: refresh tokens / SSO) → move the token to an httpOnly
  cookie session and drop the `sessionStorage` handling.
