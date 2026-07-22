# Clinova Web (frontend)

The internal React SPA — the first client of the Spring edge (ADR-0009 / **ADR-0027**). This is the
**foundation + two proven vertical slices** — **patients** (register → search → detail) and **scheduling**
(availability → book → patient-detail wiring) — not the whole UI. See [`../SPINE.md`](../SPINE.md) and
[`../docs/architecture/adr/0027-frontend-spa-stack.md`](../docs/architecture/adr/0027-frontend-spa-stack.md).

## Stack
- **React 18 + TypeScript + Vite**
- **openapi-typescript + openapi-fetch** — the API client is **generated** from the backend's OpenAPI
  spec (`/v3/api-docs`); we never hand-write DTOs the backend defines.
- **TanStack Query** — server state, with loading/error as first-class states.
- **React Router v6** — a protected-route shell.
- **CSS custom-property design tokens + CSS Modules** — `src/styles/tokens.css` is the single source of
  visual truth. IBM Plex Sans (UI) + Mono (identifiers/clinical data), self-hosted via `@fontsource`.

## Layout
```
src/
├── api/         generated schema (schema.d.ts), the typed client, and the ApiError model
├── auth/        JWT session store, AuthContext, ProtectedRoute, claim decoding
├── tenant/      subdomain (prod) / dev-header (local) tenant resolution
├── components/  shared UI: AppShell, Button, Field, DataTable, Banner, StatusChip, …
├── features/    one folder per module — pages + a use<Module>.ts hooks file
│   ├── auth/        LoginPage
│   └── patients/    list / register / detail + usePatients (queries + mutations)
├── lib/         formatting + small hooks
├── routes.tsx   route map (protected shell)
└── main.tsx     bootstrap (QueryClient, AuthProvider, Router, fonts, tokens)
```
**Adding a module** = generate types → add `features/<module>/` (pages + `use<Module>.ts`) → register
routes under the shell in `routes.tsx`.

## Run it (with the backend)

**1. Backend** (from the repo root) — needs the `local` profile so the guarded dev tenant header works:
```bash
docker compose up -d postgres            # add POSTGRES_HOST_PORT=5433 if 5432 is taken
./gradlew :app:bootRun --args='--spring.profiles.active=local'
```
> If Postgres is on a non-default port, pass `APP_DB_URL`/`OWNER_DB_URL`/`IDENTITY_DB_URL`
> (e.g. `jdbc:postgresql://localhost:5433/clinova`). If the backend runs on a non-default port, set
> `VITE_API_PROXY_TARGET` below to match.

**2. Frontend:**
```bash
cd frontend
cp .env.example .env       # VITE_DEV_TENANT_SLUG=sunrise, VITE_API_PROXY_TARGET=http://localhost:8080
npm install
npm run generate:api       # regenerate the typed client from the running backend's /v3/api-docs
npm run dev                # http://localhost:5173
```

**3. Sign in** with a seeded demo user (tenant = the `sunrise` subdomain, sent as the dev header locally):

| Role | Email | Password |
|------|-------|----------|
| Receptionist | `reception@sunrise.test` | `demo-pass-123` |
| Doctor | `dr.rao@sunrise.test` | `demo-pass-123` |
| Nurse | `nurse@sunrise.test` | `demo-pass-123` |
| Org admin | `admin@sunrise.test` | `demo-pass-123` |

(The login screen has a **Use receptionist login** shortcut.) A receptionist/doctor/orgadmin can register
patients; a nurse can view but not register (RBAC, enforced by the backend and mirrored in the UI).

### Walkthroughs
- **Patients:** register a patient → it opens the record (the chart-header screen) → find it via the list
  (exact-phone search hits the server; a name filters the page).
- **Appointments:** open **Appointments** in the sidebar → pick a provider (Dr. Rao) and a **future day**
  (near-term open slots are seeded on a fresh DB; today's morning slots may already be past) → **Book** an
  open slot → search + pick a patient → it flips to **BOOKED**. The booked appointment also shows on the
  patient's record under **Care activity → Appointments**, and the patient name in the schedule links back
  to the record. A **double-booking** (two staff, same slot) surfaces a recoverable "slot was just taken"
  and refreshes the day (ADR-0014's optimistic-lock loser). A **nurse** can view the schedule but has no
  **Book** action.

## Scripts
- `npm run dev` — dev server (proxies `/api` + `/v3/api-docs` to the backend).
- `npm run generate:api` — regenerate `src/api/schema.d.ts` from the **running** backend's spec.
- `npm run generate:api:file` — regenerate from the committed `openapi.json` snapshot (offline).
- `npm run typecheck` / `npm run build` — typecheck / production build.

## Notes / deferred (ADR-0027)
- Token is held in memory + `sessionStorage` — no refresh/rotation yet (tracks ADR-0012's auth backlog).
- `GET /api/patients` is capped/unpaginated and searches by **exact phone only** (names are encrypted at
  rest → server-side name search needs a read model). The scheduling read endpoints are unpaginated and not
  facility-filtered, and availability **creation** is API-only (no UI). Flagged as **B10** in
  `../docs/PRE_LAUNCH_BLOCKERS.md`.
- Two slices are built (patients, scheduling); every other module's screens, scheduling's own
  cancel/reschedule/recurring-availability UI, and the WhatsApp bot are deferred.
