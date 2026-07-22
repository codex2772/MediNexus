# Clinova (working name — repo: MediNexus)

A **CRM-first Healthcare Operating System** for Indian multi-specialty SMB clinics.
We own the money-and-front-office loop — *Lead → Appointment → Visit → Bill → Follow-up* —
then expand into clinical, pharmacy, lab, and IPD.

## Docs
- **[Architecture & Domain Design](docs/architecture/README.md)** — the canonical design doc:
  bounded contexts, C4 & ERD diagrams, event catalog, API specs, security, AI, and roadmap.
- **[Architecture Decision Records](docs/architecture/adr/README.md)** — ADR-0001…0026, the full
  records behind the founding decisions below.

## Running the platform spine (v0.1)

The spine is **working, runnable code** — it proves the riskiest bets before any module is built on
top: tenant isolation via Postgres **RLS**, the Spring Modulith **event registry** (transactional
outbox), and **audit-on-write** via an event listener. See [`SPINE.md`](SPINE.md) for module layout,
the RLS mechanism, and what is / isn't built.

**Prerequisites:** Java 21, Docker (for local Postgres + Testcontainers).

```bash
# 1. Start local Postgres (creates the least-privilege `clinova_app` role via an init script)
docker compose up -d postgres           # add POSTGRES_HOST_PORT=5433 if 5432 is taken

# 2. Run the app (Flyway migrates the schema + RLS policies; a demo tenant is seeded)
./gradlew :app:bootRun

# 3. Log in for a real JWT. The tenant comes from the HOST subdomain (ADR-0013), not the body —
#    with curl, set the Host header (no wildcard DNS needed locally).
TOKEN=$(curl -s -X POST http://localhost:8080/api/auth/login \
  -H 'Host: sunrise.clinova.in' -H 'Content-Type: application/json' \
  -d '{"email":"reception@sunrise.test","password":"demo-pass-123"}' \
  | python3 -c 'import sys,json;print(json.load(sys.stdin)["accessToken"])')

# 4. Exercise the vertical slice end-to-end (register a patient) — same Host + the token
curl -i -X POST http://localhost:8080/api/patients \
  -H 'Host: sunrise.clinova.in' \
  -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"fullName":"Asha Rao","phone":"+919812345678","gender":"female","dateOfBirth":"1990-04-12","facilityId":"33333333-3333-3333-3333-333333333333"}'
# → 201 Created; an async Modulith listener writes a PATIENT_REGISTERED row to audit_log.
# No token → 401; wrong facility → 403 (ABAC); this token on a different subdomain → 403 (cross-check).
```

## Running the web app (frontend, v0.1 — foundation + one slice)

The **React SPA** ([`frontend/`](frontend/)) is the first client of the Spring edge (ADR-0009 /
[ADR-0027](docs/architecture/adr/0027-frontend-spa-stack.md)). This session delivered the **foundation +
one vertical slice** (patient register → search → detail) — auth against the real JWT, an
OpenAPI-generated typed client, subdomain tenant context, a protected-route shell — **not** the whole UI.

```bash
# 1. Backend on the `local` profile (so the guarded dev tenant header is honored — no wildcard DNS locally)
./gradlew :app:bootRun --args='--spring.profiles.active=local'

# 2. Frontend (in a second terminal)
cd frontend
cp .env.example .env        # VITE_DEV_TENANT_SLUG=sunrise, VITE_API_PROXY_TARGET=http://localhost:8080
npm install
npm run generate:api        # generate the typed client from the backend's /v3/api-docs
npm run dev                 # → http://localhost:5173  (sign in: reception@sunrise.test / demo-pass-123)
```

The OpenAPI spec is at `http://localhost:8080/v3/api-docs` (Swagger UI at `/swagger-ui.html`). See
[`frontend/README.md`](frontend/README.md) for the full walkthrough, seeded roles, and conventions.


**Send a real message** (ADR-0018 — SMS/WhatsApp). The default provider is a **logging stub** (zero
external calls); a real MSG91/Gupshup provider is a config swap, and real delivery is gated by TRAI
**DLT** + WhatsApp template registration (a pre-launch blocker independent of code). Manual Lead
follow-up reuses the Lead's contact log; **real purpose-based consent** (ADR-0019) is checked first.

```bash
# Front-desk follows up on a lead (RECEPTIONIST/ORGADMIN). Reuses lead_contact_log + audits MESSAGE_SENT.
curl -i -X POST http://localhost:8080/api/communications/lead-follow-up \
  -H 'Host: sunrise.clinova.in' -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"leadId":"<lead-uuid>","channel":"WHATSAPP","facilityId":"33333333-3333-3333-3333-333333333333"}'
# → 201 Created (no consent record → opt-out-preserving default permits it). Then withdraw marketing consent:
#   POST /api/consents/withdraw {"subjectType":"LEAD","subjectId":"<lead-uuid>",
#     "purpose":"MARKETING_COMMUNICATION","capturedVia":"RECEPTION_VERBAL","facilityId":"..."}
#   → the same follow-up now returns 409 recipient_opted_out. Re-capture (GRANTED) → it sends again (latest wins).
# Outside the send window (default 09:00–21:00 IST) a manual send → 409 outside_send_window (never silently dropped).
# Appointment reminders are automated (the @Scheduled poller, off by default) — no endpoint; idempotent per appointment.
```

**Tests** (real Postgres — the RLS isolation proof and audit delivery):

```bash
./gradlew test                          # Testcontainers spins up postgres:16 automatically

# If the JVM can't reach the Docker socket directly (some sandboxed setups), run the same tests
# against an already-running Postgres instead:
POSTGRES_HOST_PORT=5433 docker compose up -d postgres
./gradlew test -PexternalDb=true -PdbUrl=jdbc:postgresql://localhost:5433/clinova
```

## Foundational decisions
- **Beachhead:** multi-specialty SMB clinics (5–50 doctors)
- **Market:** India — ABDM/ABHA interop, DPDP Act, WhatsApp-native, UPI/cash
- **Architecture:** modular monolith (DDD) → services later; Postgres + RLS multi-tenancy;
  transactional-outbox event backbone; AI-native (event-consumer copilots, human-in-the-loop)
- **Backend stack:** Java 21 + Spring Boot 3.5, Gradle, Spring Modulith (ADR-0011, supersedes the
  original NestJS choice in ADR-0003)
- **Frontend stack:** React 18 + TypeScript + Vite, OpenAPI-generated typed client, TanStack Query
  (ADR-0027) — foundation + patient slice built; rest of the UI + WhatsApp bot deferred

> **Pre-launch blockers (code-ready ≠ launch-ready).** Compliance gates recorded as ADRs, not backlog:
> **GST** invoicing needs CA sign-off (ADR-0017); **SMS/WhatsApp** sending needs TRAI DLT + WhatsApp
> Business template registration (ADR-0018); and **DPDP consent** (ADR-0019) needs legal-counsel review of
> notice text, grievance-officer designation, and breach-notification process before it counts as
> compliance. ABDM Consent Manager (health-record sharing) is a separate, deferred concern.
>
> **→ See [`docs/PRE_LAUNCH_BLOCKERS.md`](docs/PRE_LAUNCH_BLOCKERS.md)** for the full consolidated
> checklist — hard blockers (A), engineering pre-launch (B), known v1 limitations (C), and deferred
> scope (D) — swept from every ADR. Re-read it before a pilot.
