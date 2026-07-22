# Clinova Platform Spine (v0.1)

Working, runnable code that de-risks the three highest-leverage architectural bets **before** any real
module is built on top:

1. **Tenant isolation via Postgres Row-Level Security** (ADR-0005) — enforced at the database, not by
   application code.
2. **Spring Modulith event registry** as the transactional outbox (ADR-0006) — atomic event + state
   change, delivered across a module boundary.
3. **Audit-on-write** via an event listener (§14) — not inline logging.

Plus one real vertical slice — **patient registration** — through all of it.

## Module layout

Gradle multi-module; bounded contexts are **Spring Modulith modules** (packages) inside `:app`
(ADR-0011). `ApplicationModules.verify()` runs as a test and fails the build on any boundary violation.

```
clinova/
├── shared-kernel/                     (Gradle subproject — pure Java, no framework deps)
│   └── com.clinova.shared/            TenantContext, AuditableEvent
└── app/                               (Spring Boot modular monolith)
    └── com.clinova/
        ├── ClinovaApplication         @SpringBootApplication @EnableAsync @EnableScheduling
        ├── DemoDataSeeder             composition glue (app root, not a module)
        ├── platform/                  generic infra
        │   ├── tenancy/               RLS multitenancy (connection provider, resolver, @Filter aspect)
        │   ├── persistence/           the @Primary app datasource + least-privilege identityDataSource
        │   └── security/              OAuth2 resource server, JWT decode; slug-resolution + JWT→TenantContext/
        │                              cross-check filters; AccessEvaluator; TenantDirectory; dev-fallback guard
        ├── tenant/                    Tenant & Org context (Organization + slug)
        ├── iam/                       Identity & Access (AppUser+credentials, host-scoped login/JWT issuance)
        ├── tenant/ … Facility+GSTIN registry (FacilityDirectory) added for GST (ADR-0017)
        ├── patient/                   Patient CRM (Patient, PatientRegistered, REST, PatientDirectory) ── slice 1
        ├── scheduling/                Scheduling (ScheduleProvider, AppointmentSlot, booking, events) ── slice 2
        ├── lead/                      Lead / Growth (Lead, contact log, capture/status/convert) ── slice 3, lead → patient
        ├── encounter/                 Encounter (minimal clinical record, complete→trigger, EncounterDirectory) ── slice 4
        ├── billing/                   Billing (Invoice/LineItem/Payment + GST) ── slices 4–5, billing → {encounter, patient, tenant}
        ├── communication/             SMS/WhatsApp (MessageProvider seam, manual + reminder poller) ── slice 6,
        │                              communication → {lead, patient, scheduling, tenant, consent}
        ├── consent/                   DPDP purpose-based consent (ConsentRecord, ConsentDirectory) ── slice 7,
        │                              zero deps but shared; queried by communication
        ├── crypto/                    PII/PHI field encryption (FieldCipher, EncryptedStringConverter,
        │                              KeyProvider seam, PII backfill) ── slice 8; depended on by patient/lead/encounter/billing/ipd
        ├── ipd/                       IPD / bed management (Ward, Bed, Admission, BedAssignment) ── slice 9,
        │                              ipd → {tenant, patient, iam, crypto}
        ├── pharmacy/                  Pharmacy (Medicine, Stock, Dispense, DispenseRecord, StockReceipt,
        │                              PharmacyDirectory) ── slice 10, pharmacy → {tenant, encounter}; billing → pharmacy
        ├── lab/                       Lab (LabTest, LabOrder, LabOrderItem, LabResult[encrypted], LabDirectory)
        │                              ── slice 11, lab → {tenant, encounter, crypto}; billing → lab
        └── audit/                     Audit & Compliance (AuditLog, AuditEventListener)
```

Modules and their allowed dependencies are verified by `ModularityTests`. `audit` listens for the
`AuditableEvent` interface (in `shared`), so it never depends on `patient`/`iam` concrete types.
`iam` issues tokens via the framework `JwtEncoder`/`PasswordEncoder` beans (defined in
`platform.security`) — so it wires Spring beans across, with **no compile-time module dependency** on
platform (verify() stays green).

## How tenant isolation actually works (ADR-0005)

- Every tenant-scoped table (`app_user`, `patient`, `audit_log`) has RLS **ENABLE + FORCE** with a
  fail-closed policy: `tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid`,
  and a matching `WITH CHECK` so you can't write another tenant's row either.
- The app connects as **`clinova_app`** — a non-superuser, non-owner role that **cannot bypass RLS**.
  Flyway runs migrations as the owner/superuser. (A superuser bypasses RLS, which would make the test
  lie — so the app role deliberately isn't one.)
- Hibernate multi-tenancy (`CurrentTenantIdentifierResolver` + `MultiTenantConnectionProvider`) sets
  `app.current_tenant` on each connection from `TenantContext`. `TenantContext` is populated from the
  **verified JWT's `tenant_id` claim** (ADR-0012) by `JwtAuthenticationTenantFilter` — the header
  stand-in is gone. Only the claim source changed; the RLS mechanism is unchanged.
- Hibernate `@Filter` is enabled as **defense-in-depth**; RLS is the authoritative backstop.

## Authentication & authorization (ADR-0012 + ADR-0013)

- **Tenant from the host (ADR-0013):** requests arrive on `<slug>.clinova.in`; `TenantSlugResolutionFilter`
  runs *before* auth, resolves the slug → `tenant_id`, and stashes it in `HostTenantHolder`. There is
  **no `tenantId` in any request body** anymore.
- `POST /api/auth/login` uses the **host-resolved** tenant to scope the RLS-protected user lookup,
  validates credentials (BCrypt via a delegating, algorithm-prefixed encoder), and mints a signed
  **RS256 JWT** with claims `sub`, `tenant_id`, `facility_ids`, `department_ids`, `roles`. Ownership is
  **not** a claim. Login is **enumeration-safe**: unknown tenant / unknown user / wrong password all
  return an identical 401, with exactly one bcrypt comparison (dummy hash on not-found paths).
- The API is an OAuth2 **Resource Server**: every request's token is verified (signature + expiry +
  issuer) before a controller runs; missing/invalid → **401** before any tenant context is bound.
- **Cross-check (ADR-0013):** for an authenticated request the host-resolved tenant must equal the JWT
  `tenant_id` claim → **403** on mismatch (blocks a token replayed on the wrong subdomain).
- **RBAC**: roles → `ROLE_*` authorities → `@PreAuthorize("@access.canRegisterPatient(...)")`.
  **ABAC**: the reusable `access` bean checks the target **facility** (from the request) against the
  caller's `facility_ids` — per-request, against the resource, not a token verdict.
- **The one context-free read (ADR-0013):** slug→`tenant_id` resolution runs before any tenant context,
  so it uses a **dedicated `clinova_identity` DB role** that can read **only** a two-column
  `(slug, tenant_id)` view and nothing else (least-privilege, proven by test).
- **Decoupled issuer**: the local-key decoder is `@ConditionalOnMissingBean`; setting
  `spring.security.oauth2.resourceserver.jwt.issuer-uri` swaps in an external IdP with no code change.
- **Local dev:** an `X-Clinova-Dev-Tenant-Slug` header is honored **only** under the `local`/`test`
  profile + a flag; `DevTenantFallbackGuard` fails startup if that flag is ever set outside local/test.
- **Not built (deferred):** MFA, enterprise SSO, refresh tokens, logout/revocation, password reset,
  registration; **wildcard DNS + TLS** for real subdomain rollout (ADR-0013 deployment note). Signing
  key is ephemeral (dev) — production loads from a secret manager + rotation.

## Scheduling slice (ADR-0014)

The first real revenue-loop module, on the same event/audit/RLS rails as the spine:

- **Provider** is not a new identity — `ScheduleProvider` references the iam user by id (ROLE_DOCTOR)
  and holds only scheduling attributes (specialty, default slot minutes), respecting the module boundary.
- **Availability:** `POST /api/scheduling/slots` opens individual OPEN slots (no recurring rules yet).
- **Booking:** `POST /api/appointments` transitions a slot OPEN → BOOKED for a patient. RBAC/ABAC via the
  existing `access` bean (staff, facility-scoped); records `bookedVia` (STAFF_ON_BEHALF now, SELF_SERVICE
  later) so self-service is a UI addition, not a redesign. Emits `AppointmentBooked` → audit rail.
- **No double-booking (ADR-0014):** a `@Version` optimistic compare-and-set — the loser's versioned
  UPDATE matches 0 rows → 409. **No lock acquired, no Redis.** Correctness is a DB property, proven by a
  real 16-thread concurrent test (exactly one 201, `version=1`), plus a live 201-then-409 check.
- **Deferred:** cancellation, rescheduling, recurring availability rules, waitlisting,
  appointment-type/duration variance, no-show prediction.
- **Audit gap closed (this session):** provider registration and slot creation now emit
  `ProviderRegistered` / `SlotCreated` — every scheduling write rides the audit rail, not just booking.

## Lead / Growth slice (ADR-0015)

The funnel entry point — its own module, converting into the existing thin Patient (Patient scope
unchanged, ADR-0001):

- **`Lead` is a first-class aggregate**, NOT a status field on Patient. Dependency is one-way,
  `lead → patient`'s public API (`PatientDirectory` to dedupe, `PatientRegistrationService` to create);
  Patient knows nothing of Lead (verified by `ApplicationModules.verify()`).
- **Endpoints:** `POST /api/leads` (capture), `POST /api/leads/{id}/status` (NEW→CONTACTED→QUALIFIED→LOST),
  `POST /api/leads/{id}/contact-log` (append-only manual record — no messaging integration), and
  `POST /api/leads/{id}/convert`.
- **Conversion dedupe (deliberately simple):** exact phone match within the tenant → link; otherwise
  create a new minimal Patient by reusing the registration API. **Exact-match only, no fuzzy/MDM** — a
  known v1 limitation with a Revisit trigger (ADR-0015), not a real identity-resolution system. Guarded
  by an optimistic `@Version` on Lead so concurrent converts can't create two patients.
- **RBAC:** `canManageLead` = RECEPTIONIST/ORGADMIN, **deliberately not DOCTOR** (leads are front-desk/
  growth, not clinical). No separate GROWTH role yet — it would be identical permissions in v1.
- **Audit:** every Lead-aggregate write (capture, status change, conversion) emits an event → audit rail,
  proven per write type. (The contact log is itself an append-only record, not double-written to audit.)
- **Deferred (Step 9):** SMS/WhatsApp/email integration, campaign/marketing automation, fuzzy patient
  matching beyond exact phone, lead scoring/prioritization, family-member linking, consent management.

## Encounter + Billing slice — the money loop (ADR-0016)

Closes ADR-0001's revenue loop:

- **Encounter** (`encounter` module) is a minimal clinical record (ADR-0001): simple vitals, free-text
  notes, a simple diagnosis code, free-text prescription — no device/pharmacy/terminology integration.
  `appointmentId` is nullable (booked visit or walk-in; encounter creation is the only entry point).
  **COMPLETED is immutable** (no update endpoint — clinical-record integrity; amendments deferred).
- **Trigger (event-driven, ADR-0016):** completing an encounter emits `EncounterCompleted`; a listener in
  `billing` auto-creates a **DRAFT** invoice (idempotent). Dependency is one-way `billing → encounter`
  (billing reads `EncounterDirectory`); encounter knows nothing of billing (verified).
- **Safety boundary:** auto-drafting is safe because a DRAFT isn't payable; making it **ISSUED** (payable,
  patient-facing) is a **manual human checkpoint**. Automate the draft, gate the issue.
- **Invoice balance design:** money is integer paise; the stored status is the human lifecycle
  {DRAFT, ISSUED, CANCELLED}, and the **paid-state {UNPAID/PARTIALLY_PAID/PAID} is DERIVED** from
  append-only `payment` rows. Recording a payment is a pure insert with **no lock and no invoice-row
  contention** (unlike ADR-0014's version-guarded booking) — two front-desk staff recording two real
  partial payments both succeed; deriving avoids the concurrent status-recompute race.
- **RBAC:** `canWriteEncounter` = **DOCTOR only** (clinical act); `canManageBilling` =
  **RECEPTIONIST/ORGADMIN, not DOCTOR** (financial, separated from clinical). A real boundary, no new role.
- **Audit — no gaps:** every encounter write (created, completed) and every billing write (invoice
  created, line item added, issued, payment recorded, cancelled) rides the rail; proven per type.
- **GST/tax is now built (ADR-0017 — see below).** An ISSUED invoice is a structurally correct GST tax
  invoice. Remaining billing deferrals: insurance/claims, estimates/packages, refunds, payment-gateway,
  encounter amendments, walk-in as a distinct intake flow, pharmacy/lab order integration off prescriptions.

## GST tax invoicing (ADR-0017)

Closes the ADR-0016 GST blocker to *structurally correct* (not a tax-law engine):

- **Facility-level GSTIN.** GST registration is state-wise, so GSTIN + legal name + address + state code
  live on `Facility` (new registry in the `tenant` module, one GSTIN per facility). `billing` reads it at
  issue via `FacilityDirectory` (one-way `billing → tenant`).
- **Per-line tax config:** `hsnSacCode`, `taxCategory ∈ {EXEMPT, TAXABLE}`, `gstRatePercent` — data, not
  hardcoded. Consultation defaults to **EXEMPT**.
- **Numbering (deliberate break from ADR-0014's optimistic model):** the legal sequential number is
  assigned **only at ISSUE**, per `(GSTIN, financial-year)`, via an **atomic locked counter**
  (`INSERT … ON CONFLICT DO UPDATE … RETURNING`, committed with the issue tx). **NOT a Postgres SEQUENCE**
  — `nextval()` burns a number on rollback → a permanent gap → a real GST violation. A gap is
  unrecoverable, and issuance is low-frequency + human-gated, so a lock is the right call here even though
  the project otherwise prefers optimistic/append-only. Proven gap-free under concurrent issues + rollbacks.
- **Tax split:** CGST + SGST computed from taxable lines at issue, **intra-state** (supplier state ==
  place of supply). **IGST / inter-state deferred** (needs recipient state; B2C usually doesn't capture it).
- **Snapshot at issue:** number, date, supplier GSTIN/legal-name/address, place of supply, CGST/SGST — so
  the legal document is immutable. Recipient name (patient) snapshotted at draft. Recipient **address is
  absent** (Patient stays thin — ADR-0001); fine for small-value B2C, **required for B2B/>₹50k** (flagged).
- **⚠ NOT tax advice — CA sign-off is mandatory.** This makes GST-compliant invoicing *technically
  possible*. **Actual HSN/SAC assignment, rate correctness, and exemption categorisation MUST be reviewed
  and signed off by a qualified CA / tax consultant before any invoice is issued to a real patient.** The
  default consultation SAC/EXEMPT in code are **placeholders pending that review**.
- **Deferred (Step 9):** e-invoicing / IRN + dynamic QR (turnover-threshold-gated), credit/debit notes,
  reverse charge, TDS/TCS, GSTR return-filing, IGST / inter-state, formal GST rounding, shared-GSTIN
  facility grouping, PDF/print template (fast-follow).

## Communication — SMS/WhatsApp (ADR-0018)

Closes the follow-up leg of the revenue loop: the first channel that actually *sends*.

- **Provider abstraction:** a `MessageProvider` seam; the default `LoggingMessageProvider` makes **zero
  external calls** (wired via `@ConditionalOnMissingBean` on a `@Bean` method). A real MSG91/Gupshup
  provider slots in behind a config/profile gate with **env-only credentials** — a config swap, no caller
  change (the ADR-0012 issuer-decoupling pattern reused).
- **⚠ Pre-launch blocker (operational, not code):** SMS needs **TRAI DLT** sender + template
  registration; WhatsApp needs Meta template approval. Real delivery is blocked until these exist,
  **independent of code readiness** — same posture as the GST/CA gate.
- **Two triggers:** *manual* Lead follow-up (RECEPTIONIST/ORGADMIN, `canManageLead`), which **reuses the
  Lead's `lead_contact_log`** rather than duplicating it; and *automated* appointment reminders — the
  first time-based trigger, a `@Scheduled` **poller** (off by default; ADR-0018 §4 records the exact
  trigger to graduate to a job scheduler).
- **Idempotency (ADR-0018 §6):** a unique `message_request(tenant_id, appointment_id, reminder_type)` —
  the DB rejects the second writer, so a reminder fires **exactly once per appointment** even under
  overlapping concurrent polls. Same "let the database reject the second writer" spine as ADR-0014/0017.
- **Consent gate:** checked immediately before every send against the real **Consent Management** module
  (ADR-0019, below) for the specific purpose — a manual follow-up checks `MARKETING_COMMUNICATION`, a
  reminder checks `TREATMENT_COMMUNICATION`. (This replaced the original `do_not_contact` placeholder.)
- **Send window (ADR-0018 §5):** config-driven quiet hours (IST). Manual send outside window → **reject**
  (409); reminder outside window → **hold** (no row; next in-window poll sends it). Never a silent drop.
- **System-job tenant binding (ADR-0018 §7):** the poller enumerates tenants from the non-RLS
  `organization` table and sets `TenantContext` **before** each transaction — no `doWork` needed (unlike
  async listeners, the poller opens the transaction after context is set).
- **Deferred (Step 9):** delivery-status webhooks, inbound/two-way, campaigns/broadcast, template-authoring
  UI, email channel, the DLT/WhatsApp registration workflow itself, multi-instance poller coordination, and
  retry of stuck-QUEUED messages.

## Consent Management — DPDP purpose-based consent (ADR-0019)

Pays down debt flagged three times (ADR-0015, ADR-0018, and the `do_not_contact` placeholder): **replaces
the single opt-out boolean with real, purpose-limited consent records.**

- **Purpose-based (ADR-0019):** a `ConsentRecord` per `(subject, purpose)`, purposes
  `MARKETING_COMMUNICATION` vs `TREATMENT_COMMUNICATION` — genuinely separate, because DPDP requires
  purpose-specific consent and a patient may opt out of marketing while still needing appointment reminders.
- **Append-only, derive-latest (reuses ADR-0016's Payment reasoning):** grant/withdraw are new rows;
  effective status = the **latest** record per `(subject, purpose)`. Withdrawal never overwrites history —
  a past send made while consent was live was lawful, and that evidence must survive.
- **Records `capturedVia` / `capturedBy` / `noticeVersion`** — we record *which* notice was in effect (a
  tag, not managed content). Tenant-scoped (consent is to the org/data-fiduciary, not a facility), RLS-protected.
- **Staff-mediated (ADR-0019):** capture + withdraw endpoints, `canManageConsent` (RECEPTIONIST/ORGADMIN).
  "Withdrawal as easy as granting" is satisfied **for staff**; self-service for the data principal is deferred.
- **v1 gate is opt-out-preserving (flagged):** `mayContact` = latest record is not `WITHDRAWN`; **absence
  permits contact**. Strict opt-in (no send without a `GRANTED` record) is deferred until consent capture
  exists at every subject-creation entry point — flagged, not silently resolved.
- **`do_not_contact` retired:** V11 migrates every `do_not_contact = true` row to a WITHDRAWN /
  `MARKETING_COMMUNICATION` / `MIGRATED_LEGACY` record (preserving marketing opt-outs), then **drops the
  column** from Lead and Patient — single source of truth. *Behaviour change, stated not silent: a
  previously fully-blocked subject now still has marketing suppressed but receives treatment reminders again
  (the old flag over-blocked).* Done as a Flyway SQL migration (atomic, run-once, no two-sources-of-truth window).
- **Audit ≈ the compliance evidence:** every capture/withdrawal emits `CONSENT_GRANTED`/`CONSENT_WITHDRAWN`
  on the rail — for this module the audit trail is close to the actual DPDP proof (what, when, how).
- **⚠ NOT a complete DPDP program — legal review required.** This makes purpose-based consent tracking
  technically possible; actual notice text, grievance-officer designation, breach-notification process,
  data-principal-rights handling, and any required registration **must be reviewed by qualified legal
  counsel** before relying on this as compliance evidence — same posture as GST/CA and DLT/WhatsApp.
- **≠ ABDM Consent Manager.** This is DPDP *data-processing* consent for our own communications. ABDM's
  Consent Manager (health-record sharing over the ABDM network) is a **separate artifact — deferred**.
- **Deferred (Step 9):** self-service patient portal, formal data-principal-rights handling
  (access/correction/erasure), grievance redressal, ABDM Consent Manager integration, notice-content
  versioning/management UI, multi-language notices, consent expiry/renewal automation, strict opt-in.

## PII/PHI field encryption at rest (ADR-0020)

Closes **B3** in [`docs/PRE_LAUNCH_BLOCKERS.md`](docs/PRE_LAUNCH_BLOCKERS.md) — a **second, independent
layer under RLS**, not a duplicate of it.

- **Different threat model (stated):** RLS stops a tenant's *app role* from crossing tenants (and already
  assumes that credential could be compromised). **Field encryption** defends against whoever reads the
  **raw table** — DBA, stolen backup, compromised credential — who then sees only ciphertext. Complementary.
- **Mechanism:** app-level **AES-256-GCM** via a JPA `AttributeConverter`, random IV per value →
  **non-deterministic** ciphertext (`enc:<keyId>:<b64>`). Built layer; TDE/disk encryption is mandated as
  the cheap infra baseline on top.
- **Key management:** a **`KeyProvider` seam** (ADR-0018-style) — dev default `LocalDevKeyProvider` (derives
  keys from a config master secret, **deterministic across restarts**, logs a non-production warning), real
  KMS binding behind a config flag (env creds, never committed). Envelope-shaped: `keyId` in every
  ciphertext ⇒ rotation without a one-pass re-encrypt.
- **Scope (deliberate, §3):** `patient.full_name/phone`, `lead.contact_name/phone/email`,
  `encounter.clinical_notes/diagnosis_code/prescription` (highest-sensitivity, scoped in explicitly),
  `invoice.recipient_name`. NOT encrypted: UUIDs, status enums, paise, MRN, numeric vitals, gender/DOB
  (quasi-identifier), supplier GSTIN/name (clinic's own public tax identity).
- **Phone dedupe preserved (§4):** a deterministic **`phone_bidx` blind index** (HMAC) for
  `WHERE phone_bidx = ?` — the encrypted phone stays non-deterministic. Rejected both downgrading phone to
  deterministic encryption (leaks equality) and silently breaking dedupe.
- **Existing data migrated in place:** V12 adds the blind-index column; V13 (Java migration) encrypts
  pre-existing plaintext + populates the index — idempotent, not new-rows-only.
- **Audit-on-read:** viewing the Encounter clinical record emits `CLINICAL_RECORD_VIEWED` — scoped to the
  clinical-detail view, not universal read-logging (which would be huge volume, low value).
- **Audit/event shadow-copy CLOSED (ADR-0021):** PII/PHI is removed from event payloads and audit
  snapshots — proven plaintext-free in **both** durable sinks, `audit_log.new_state` AND
  `event_publication.serialized_event` (Spring Modulith serializes the whole event object). The diagnosis
  is no longer embedded in the invoice line description; a generic audit-layer redactor future-proofs
  `audit_log`. Consumers that need a value read it decrypted **in-flight** via the source module's API
  (billing → `EncounterDirectory`), never from a persisted event.
- **KMS-backed provider built + proven (ADR-0022):** `VaultKeyProvider` does real **envelope encryption** —
  the KEK stays in the KMS (Vault transit, `exportable:false`), the app caches only a KMS-**wrapped DEK**
  (chose DEK-cache over per-field KMS calls — the access pattern is many small encrypts per request; DEK
  cache is the flagged tradeoff). Selected by `clinova.crypto.provider=vault`; dev/CI stay on LocalDev.
  keyId = DEK version, so **rotation is real**: `rotate()` mints a new DEK, old + new keyIds coexist and
  decrypt (proven across a simulated restart). Wrapped DEKs persist in `field_encryption_key` (V14) — safe,
  opaque without the KEK. Proven against a **live local Vault** container, offline (`VaultKmsIntegrationTest`,
  gated by `-PkmsTest=true`). **dev↔KMS are intentionally separate key domains** (a `localv1` value isn't
  decryptable by the KMS provider, by design).
- **⚠ Residual, FLAGGED:** the **cloud KMS client** (AWS/GCP) is a config/client swap to be validated in a
  real cloud env at deploy (no egress here); **automated rotation scheduling** + a **bulk re-encryption**
  sweep are deferred (the *mechanism* is built); **TDE** is an infra checklist item; `event_publication`
  future-proofing rests on convention + a test (ADR-0021). **CI/tests run on the dev provider** (no external
  KMS dependency), so the suite is never blocked on a KMS.
- **Deferred (Step 10):** automated **key-rotation execution** (architecture supports it, the sweep isn't
  built), field encryption for future modules (Pharmacy/Lab/Insurance), audit-snapshot PII minimization,
  communication PII copies (`message_request.recipient_phone`/`rendered_content`, `lead_contact_log.note`),
  searchable encryption beyond the phone blind index, encrypting `date_of_birth`.

## IPD / bed management — the first Hospital-OS module (ADR-0023)

The first module modelling **continuous occupancy over time** (vs. the discrete events of every prior
slice): a patient occupies a bed from admission to discharge, transfers mid-stay, and a bed can't be
double-occupied.

- **Model (ADR-0023 §1):** `Bed` has a current `state` (VACANT/OCCUPIED); occupancy history is the
  append-only `BedAssignment` stream (`from_ts`/`to_ts`, `to_ts IS NULL` = active). Same "current state +
  append-only history" pattern as Billing's Payment / Consent — **not** event sourcing (deliberately).
- **Double-occupancy guard (ADR-0023 §2 = ADR-0014 in a new shape):** optimistic **`@Version`
  compare-and-set** on the Bed (VACANT↔OCCUPIED) — one winner, loser 409 — plus a **partial-unique index**
  `bed_assignment(tenant_id, bed_id) WHERE to_ts IS NULL` (≤1 active assignment per bed) as a structural
  backstop. The database rejects the second writer.
- **Transfer is one atomic transaction (§4):** close the source assignment, open the target's, vacate the
  source, occupy the target, repoint `admission.current_bed_id`. MVCC ⇒ **no committed state ever shows a
  patient in two beds or zero beds**; a lost target-`@Version` race rolls the whole transfer back.
- **Discharge is terminal + immutable (§5):** like a COMPLETED encounter — a readmission is a new Admission.
- **Role:** a **NURSE role is added** (ward operations: admit/transfer/discharge = NURSE/ORGADMIN) — a
  genuinely distinct floor boundary, unlike the deferred GROWTH role (ADR-0015). Ward/bed setup = ORGADMIN.
  Patient + admitting-doctor are references via existing directories (`PatientDirectory`, new `UserDirectory`).
- **The admission reason is clinical free-text → encrypted at rest (ADR-0020) and kept out of event
  payloads (ADR-0021)** — verified 0 plaintext in the admission column, `audit_log`, and `event_publication`.
- **IPD billing built (ADR-0024):** on `PatientDischarged`, billing auto-drafts an **inpatient Invoice**
  (the *same* Invoice aggregate, `admission_id` instead of `encounter_id` — reuse, not a fork) with one
  **bed-day line per stay segment** from `BedAssignment.from_ts/to_ts`, priced at that ward type's tariff
  (`bed_day_tariff` table + config defaults). billing → ipd (one-way, verified), consuming `IpdDirectory`.
  **TAXABLE** — the first real exercise of ADR-0017's CGST/SGST split (the consultation is EXEMPT). Day-count
  `ceil(24h)` min 1, per segment (flagged CA/policy). `unique(admission_id)` → exactly one invoice per
  discharge. Auto-draft, gate-issue (ADR-0016). Tariffs are RLS-protected + audited.
- **Deferred (Step 8):** interim/daily-accrual billing (a second poster), package/procedure charges beyond
  bed-days, pharmacy/lab/consumables during stay, insurance/TPA inpatient claims, estimate-vs-final
  reconciliation, discounts/concessions; and (occupancy) nursing notes/vitals, ICU/OT workflows,
  bed-availability dashboards, LOS analytics, ward-transfer approvals.

## Pharmacy — inventory, dispensing, and dispensed→billable (ADR-0025)

Closes the loop left open since Encounter: prescriptions were free-text that led nowhere. Pharmacy adds a
medicine catalog + stock, dispensing **against** that prescription, and dispensed items becoming charges.

- **Inventory model (ADR-0025 §1):** a single on-hand `quantity` per `(medicine, facility)`. **Batches, expiry,
  and FEFO are deliberately deferred** — a stated v1 limit that makes v1 **not safe for real dispensing** until
  the safety work lands (trigger: expiry-driven picking, recall, patient safety). Medicines are a tenant-level
  **catalog** (a shared product list, not patient PII).
- **Overselling guard (ADR-0025 §2 — the DB rejects the second writer, in a third shape):** an **atomic
  conditional `UPDATE stock SET quantity = quantity - :n WHERE … AND quantity >= :n`** (rows-affected = 1 win /
  0 insufficient) with **`CHECK (quantity >= 0)`** as the structural backstop. We **rejected `@Version`** here:
  a version compare-and-set thrashes on a plain quantity (every concurrent decrement retries), whereas the
  conditional UPDATE is a single compare-and-subtract the engine serializes on the row lock. Stock-in is the
  mirror: `INSERT … ON CONFLICT (tenant,facility,medicine) DO UPDATE SET quantity = quantity + excluded`.
- **Dispensing links to the Rx by REFERENCE (§3):** the pharmacist selects the encounter and records what is
  dispensed; the system **does not parse** the free-text prescription (structured e-prescribing deferred). No
  clinical free-text enters pharmacy — it references `encounter_id`; the Rx stays encrypted on the encounter
  (ADR-0020/0021). One dispense = a `Dispense` header + append-only `DispenseRecord` lines (price/GST/HSN
  **snapshotted** at dispense, so the bill reflects what went out at that price — billing never re-looks-up).
- **Role — a PHARMACIST role is added** (the NURSE test, not the deferred GROWTH role): dispensing is a distinct
  **licensed** function. This also gives a real **prescribe/dispense separation of duties** — DOCTOR writes the
  Rx (encounter) but **cannot** dispense; PHARMACIST/ORGADMIN dispense but cannot write clinical records. Catalog
  is tenant-level (org-scoped check); stock-in and dispensing are facility-scoped ABAC (`canManagePharmacy`).
- **Dispensed → billable (§4):** billing consumes `MedicinesDispensed` and reads `PharmacyDirectory` — one-way
  **`billing → pharmacy`**, the *same* direction/shape as `billing → encounter`/`→ ipd`, verified by
  `ModularityTests`. The directory DTO is **dependency-neutral** (a `taxable` boolean + rate + HSN, **not**
  billing's `TaxCategory`) so pharmacy never imports a billing type — no cycle; billing owns the mapping. Same
  Invoice aggregate (`dispense_id` origin, reuse not fork), **TAXABLE** medicine lines, `unique(dispense_id)`
  idempotency, auto-draft + gate-issue (ADR-0016).
- **Every write audited, IDs only (§6):** `MEDICINE_ADDED`, `STOCK_RECEIVED`, `MEDICINES_DISPENSED` carry ids +
  counts, no patient/clinical text (ADR-0021, proven: 0 audit rows contain the planted Rx sentinel). Five new
  RLS+FORCE tables (`medicine`, `stock`, `dispense`, `dispense_record`, `stock_receipt`).
- **Deferred (Step 7) — flagged, not silently resolved:** supplier/PO/procurement, structured e-prescribing,
  **drug-interaction & allergy checking**, batch recall, **controlled-substance register/scheduling**,
  stock-take, reorder alerts, returns. **Drug-safety checking and the controlled-substance register are a hard
  pre-launch blocker** (like GST/CA and DPDP — they need real clinical + regulatory input), recorded in
  `docs/PRE_LAUNCH_BLOCKERS.md`; batches/expiry gate real dispensing too.

## Lab — orders, encrypted results with audit-on-read, and orders→billing (ADR-0026)

Closes the diagnostics loop: a doctor orders tests from an encounter, the lab fulfils them through a status
lifecycle, and ordered tests become charges. The closest analogue to Pharmacy — an order raised against an
encounter, fulfilled by a distinct licensed actor, then billed — but with the platform's **most sensitive
clinical data** at its centre.

- **Order lifecycle (ADR-0026 §1):** `LabOrder` current-state `status` (ORDERED→COLLECTED→RESULTED→REPORTED,
  or CANCELLED before results) + append-only `LabResult` history — the same state+history pattern as every
  prior module, **not** event-sourcing. **REPORTED is immutable** (like a COMPLETED encounter / DISCHARGED
  admission): a correction is a **new appended** `LabResult` (`is_amendment`), never an edit. `@Version` on
  the order makes each transition a **single-winner race** — two technicians resulting the same order → one
  wins, the rest 409 (proven, same rigor as IPD transfer).
- **Result sensitivity (ADR-0026 §2) — the strongest use of ADR-0020/0021 so far:** `result_value` and
  `interpretation` are **encrypted at rest**, kept **out of both durable sinks** (event payloads carry only
  `{orderId, testId}` ids — never the value or the flag), and **read-audited** (`LAB_RESULT_VIEWED`, ids
  only). Lab results are exactly the category audit-on-read (ADR-0020 §5) was built for. **Flagged residual:**
  the coarse `abnormal_flag` is kept plaintext as a deliberate operational signal (a future critical-value
  workflow needs it) — same honest-scoping posture as ADR-0020 leaving `date_of_birth` operational.
- **Reference ranges (ADR-0026 §3):** v1 stores value + unit + optional free-text range + a **manually-set**
  abnormal flag (NORMAL/ABNORMAL/CRITICAL). **Structured range logic (auto-flagging, delta-checks,
  age/sex-specific ranges) is deferred** — trigger: analyzer/LIS integration.
- **Role (ADR-0026 §6) — a LAB_TECHNICIAN role is added** (the NURSE/PHARMACIST test again): running the
  bench is a distinct licensed function. This yields **order/fulfil separation of duties**: the DOCTOR orders
  (`canOrderLab`, DOCTOR only) but cannot run the bench; the LAB_TECHNICIAN collects/results/reports
  (`canManageLabFulfilment`) but cannot order; viewing a result is an audited clinical read
  (`canViewLabResult`, DOCTOR/LAB_TECHNICIAN/ORGADMIN).
- **Orders→billing (ADR-0026 §4):** billing consumes `LabOrdered` + reads `LabDirectory` — one-way
  **`billing → lab`**, verified by `ModularityTests`, dependency-neutral DTO (no billing type in lab). A
  **fourth invoice origin** (`encounter` XOR `admission` XOR `dispense` XOR `lab_order`); billed **at order
  time** (the commitment is ordering, not reporting); `unique(lab_order_id)` idempotency (proven). Diagnostic
  services are **EXEMPT by default** (ADR-0026 §5) — the first auto-draft path whose lines are typically
  EXEMPT, a deliberate contrast with TAXABLE medicines/bed charges.
- **Deferred (Step 7):** analyzer/instrument (HL7/LIS) integration, structured reference-range/delta-check
  logic, external-lab referral/send-outs, sample barcoding/tracking, panel/profile composition, cumulative
  result trending, and **critical-value alerting / result-acknowledgement workflow**. The last is a
  **patient-safety gap** — v1 can record a CRITICAL flag but has no alert/escalation workflow, so it must not
  be relied on as the critical-result notification path until built + clinically signed off (recorded in
  `docs/PRE_LAUNCH_BLOCKERS.md`, alongside Pharmacy's drug-safety gate).

## Frontend — the first client, foundation + one slice (ADR-0027)

The frontend equivalent of this spine: prove the hard cross-cutting pieces end-to-end through **one** real
workflow before any breadth. Lives in [`frontend/`](frontend/) (a Vite project, not a Gradle module).

- **Stack (ADR-0027):** **React + TypeScript + Vite**; **React Router** protected shell; **TanStack Query**
  for server state (loading/error as first-class states); **CSS-token + CSS-Modules** bespoke clinical
  design (IBM Plex Sans + Mono, mono for every identifier — the signature). No Tailwind / component kit.
- **The client is GENERATED, not hand-written (ADR-0009 made real):** the backend now exposes an OpenAPI
  spec at **`/v3/api-docs`** via **springdoc** (this did not exist — it was the first thing surfaced).
  `openapi-typescript` generates `src/api/schema.d.ts` from it; a tiny `openapi-fetch` client consumes
  those types. The frontend never hand-writes a DTO the backend defines; drift is a **build-time** error.
- **Auth + tenant end-to-end (the hardest piece, ADR-0012/0013):** real `/api/auth/login` → RS256 JWT held
  in memory + `sessionStorage`; one client middleware attaches the bearer and **ends the session on any
  401** (→ `/login`, no silent failure). Tenant comes from the routed **Host** in prod
  (`<slug>.clinova.in`); locally the client sends the **guarded `X-Clinova-Dev-Tenant-Slug` header** (the
  existing ADR-0013 dev fallback — no new mechanism) through the Vite dev proxy. A `ProtectedRoute` gate
  wraps the `AppShell`.
- **The one slice:** **patient register → search → detail.** A receptionist logs in, registers a patient
  (real `POST /api/patients`), sees them in a list, searches by exact phone (server-side blind index),
  opens the record. Every real API state is rendered as a first-class UI state: **400** field errors land
  on the field, **401** redirects to login, **403** shows an authorized-message (and the register button is
  RBAC-gated in the UI), **409** surfaces meaningfully. Verified in a real browser end-to-end.
- **Conventions for the next module's screens:** `src/{api,auth,tenant,components,features,lib}`;
  cross-cutting infra built once; each module is a `features/<module>/` folder + a `use<Module>.ts` hook
  file (queries/mutations over the typed client) + pages registered under the shell. "Add the scheduling
  screens" is now a known shape — the frontend echo of "add the next backend module".
- **Backend gaps flagged (Step 9, not hacked around):** `GET /api/patients` list is **capped/unpaginated**
  and search is **exact-phone only** (names are encrypted at rest → need a read model for name search); no
  `/me` endpoint; OpenAPI docs are dev-public. Recorded as **B10** in `docs/PRE_LAUNCH_BLOCKERS.md`.

### Scheduling slice (frontend, module #2 — ADR-0027 pattern generalizes)

Built to prove "add a module's screens" is a known shape, not a fresh design problem. It held (typechecked
first try, same `features/scheduling/` + `useScheduling.ts` shape).

- **Screens:** a provider **availability day view** — the first non-tabular layout, a purpose-built
  **`DaySchedule`** time-line (added to the shared set, since a schedule reads worse as a `DataTable`) with
  a provider picker + day navigation; **booking** via a **`Modal`** (also new shared) that **reuses the
  patient search** from slice 1 (a new `PatientPicker` wrapping `usePatientList` — first cross-feature
  reuse); and the **patient-detail "Appointments"** placeholder from slice 1 **wired to real data**
  (`usePatientAppointments`) — the detail page growing exactly as designed.
- **The 409 double-booking conflict is handled as a first-class, recoverable state** (ADR-0014's optimistic
  -lock loser): "this slot was just taken", the day auto-refreshes to drop it, and the user picks another —
  proven in-browser by racing a real concurrent booking against an open dialog.
- **RBAC mirrored:** a NURSE can view the schedule but not book (backend `canViewSchedule` vs
  `canBookAppointment`); the Book action is hidden for non-booking roles and 403 is handled.
- **Backend read endpoints added (Step 9):** the scheduling controllers were **write-only** — added
  `GET /api/scheduling/providers`, `GET /api/scheduling/slots`, `GET /api/appointments?patientId=` (provider
  names via a new `UserDirectory.findDisplayName`, scheduling→iam). Slot windows are unpaginated (bounded by
  day) and not facility-filtered; availability *creation* + cancel/reschedule/recurring stay API-only/
  deferred (backend defers them too). Recorded under **B10**.
- **Convention notes:** shared-primitive set grew by design (`DaySchedule`, `Modal`, `Button size`);
  cross-feature reuse works but `features/patients`↔`features/scheduling` now import each other (a coupling
  smell to watch — lift shared domain components out if it spreads); scheduling returns its query DTOs
  directly as API types (dropped the patient slice's separate response-record duplication).

- **Still deferred (the large remainder):** every other module's screens (billing, encounter, pharmacy,
  lab, IPD, leads, consent, reports), scheduling's own cancel/reschedule/recurring-availability/waitlist +
  multi-day calendar, and the **WhatsApp bot** peer client — plus the bucket-B/frontend launch gates
  (client auth hardening, prod edge). See B6.

## What runs, and the proof

| Check | How | Result |
|-------|-----|--------|
| Module boundaries | `ModularityTests` → `ApplicationModules.verify()` | ✅ pass |
| RLS **read** isolation | raw SQL as `clinova_app`, scoped to tenant B, `SELECT … WHERE id = <A's patient>` (no tenant predicate) | ✅ returns 0 rows |
| RLS **write** isolation | scoped to B: `UPDATE` A's row → 0 rows; `INSERT` a row owned by A → `WITH CHECK` violation | ✅ blocked |
| Vertical slice (host-auth) | login on subdomain → JWT → `POST /api/patients` (Bearer) → write → `PatientRegistered` → audit row | ✅ 201 + audit row |
| Event delivery | Modulith `event_publication` after run | ✅ 0 incomplete publications |
| AuthN | no token / bad token → 401 before context bound | ✅ 401 |
| RBAC + ABAC | wrong-facility register with a valid token | ✅ 403 |
| Host↔JWT cross-check | tenant A's token replayed on tenant B's subdomain | ✅ 403 |
| Login enumeration | unknown tenant / unknown user / wrong password | ✅ identical 401, one bcrypt each |
| Identity role least-privilege | `clinova_identity` reads directory; denied on every base table | ✅ permission denied |
| Dev fallback guard | flag true outside local/test | ✅ startup fails fast |
| Pool safety — fail-closed | raw checkout with empty/unset `app.current_tenant` | ✅ 0 rows (not open) |
| Pool safety — no leak | exception mid-tx under tenant A → next checkout of same connection | ✅ GUC blank, 0 rows |
| **Booking concurrency** | 16 real concurrent HTTP bookings of one slot (`SlotBookingConcurrencyTest`) | ✅ exactly 1×201, 15×409, slot `version=1` |
| **Scheduling RLS** | raw SQL on `appointment_slot`/`schedule_provider`, cross-tenant, no predicate | ✅ 0 rows read; UPDATE 0 rows; INSERT `WITH CHECK` violation |
| **Scheduling audit gap closed** | register provider + open slot (`SchedulingAuditTest`) | ✅ PROVIDER_REGISTERED + SLOT_CREATED audited |
| **Lead funnel + audit** | capture → status → contact-log → convert; re-convert (`LeadFlowIntegrationTest`) | ✅ each write audited; re-convert 409 |
| **Lead conversion dedupe** | convert a lead whose phone matches an existing patient | ✅ links (no duplicate); no-match → new patient |
| **Lead RBAC** | DOCTOR token manages a lead | ✅ 403 (canManageLead = RECEPTIONIST/ORGADMIN) |
| **Lead RLS** | raw SQL on `lead`, cross-tenant, no predicate | ✅ 0 rows read; UPDATE 0 rows; INSERT `WITH CHECK` violation |
| **Money loop + audit** | doctor completes encounter → auto-DRAFT invoice → issue → pay to PAID (`MoneyLoopIntegrationTest`) | ✅ every write audited; derived PARTIALLY_PAID→PAID |
| **Clinical/financial roles** | DOCTOR reads billing; RECEPTIONIST writes an encounter | ✅ both 403 (separation enforced) |
| **DRAFT not payable** | record a payment before ISSUE | ✅ 409 |
| **Encounter + Billing RLS** | raw SQL on `encounter`/`invoice`/`invoice_line_item`/`payment`, cross-tenant | ✅ 0 rows read; UPDATE 0 rows; INSERT `WITH CHECK` violation |
| **GST invoice numbering (gap-free)** | 10 concurrent issues + 4 deliberate mid-tx rollbacks, one GSTIN/FY (`InvoiceNumberingConcurrencyTest`) | ✅ issued seqs exactly 1..10 — no gaps, no duplicates |
| **GST tax invoice** | issue a taxable invoice; assert number + GSTIN + CGST/SGST + place of supply (`MoneyLoopIntegrationTest`) | ✅ `INV/26-27/00001`, CGST/SGST computed, issuance audit carries the number |
| **GST-state RLS** | raw SQL on `facility` + `invoice_number_counter`, cross-tenant | ✅ 0 rows read; INSERT `WITH CHECK` violation |
| **Reminder idempotency (exactly-once)** | 8 overlapping concurrent polls of one due appointment + a counting provider (`ReminderIdempotencyConcurrencyTest`) | ✅ exactly 1 `message_request`, **exactly 1 provider call**, SENT + audited; re-poll → still 1 |
| **Consent gate (real state)** | withdraw MARKETING for a lead → manual send; withdraw TREATMENT for a patient → reminder | ✅ 409 `recipient_opted_out` / reminder suppressed — checked against `ConsentDirectory`, not a boolean |
| **Consent derive-latest + history** | grant→withdraw→re-grant one `(subject,purpose)`; purpose separation (`ConsentFlowIntegrationTest`) | ✅ latest wins each step; 3 rows kept (append-only); MARKETING withdrawal leaves TREATMENT permitted |
| **Consent audit = evidence** | capture + withdraw | ✅ `CONSENT_GRANTED` / `CONSENT_WITHDRAWN` audited |
| **do_not_contact migration** | replay real Flyway to V10, seed opt-outs, migrate to V11 in an isolated schema (`OptOutConsentMigrationTest`) | ✅ opted-out→WITHDRAWN/MARKETING/MIGRATED_LEGACY; contactable→none; column dropped from lead+patient |
| **Consent RLS** | raw SQL on `consent_record`, cross-tenant, no predicate | ✅ 0 rows read; UPDATE 0 rows; INSERT `WITH CHECK` violation |
| **Send window** | boundary + IST-vs-UTC instants (`SendWindowGuardTest`) | ✅ inclusive start, exclusive end, evaluated in IST |
| **Manual follow-up + audit** | send a real message; reuse `lead_contact_log`; audit (`ManualFollowUpIntegrationTest`) | ✅ SENT + 1 contact-log row + MESSAGE_SENT audited |
| **Communication RLS** | raw SQL on `message_request`, cross-tenant, no predicate | ✅ 0 rows read; UPDATE 0 rows; INSERT `WITH CHECK` violation |
| **Field encryption at rest** | direct JDBC read of name/phone/clinical/recipient columns, bypassing JPA (`FieldEncryptionRawSqlTest`) | ✅ ciphertext `enc:…`, plaintext appears nowhere; app still round-trips plaintext |
| **PII backfill migration** | seed plaintext rows, run the real V13 backfill (`PiiBackfillMigrationTest`) | ✅ pre-existing rows become ciphertext + blind index; decrypt to original; idempotent |
| **Phone dedupe post-encryption** | register patient, convert a same-phone lead (`PhoneDedupeAfterEncryptionTest`) | ✅ links existing patient via blind index though stored phone is ciphertext |
| **Audit-on-read (clinical)** | view an encounter's clinical record (`ClinicalReadAuditTest`) | ✅ `CLINICAL_RECORD_VIEWED` audited; view returns decrypted detail |
| **No PII in audit / event sinks** | write PII, raw-SQL scan `audit_log.new_state` + `event_publication.serialized_event` (`AuditTrailNoPiiRawSqlTest`) | ✅ 0 sentinel occurrences in either sink; audit rows still present (audited without the value) |
| **Audit redactor net** | redact a snapshot with PII keys (`PiiSnapshotRedactorTest`) | ✅ sensitive keys → `[redacted]`, operational keys kept |
| **KMS envelope (real Vault)** | encrypt via a KMS-issued DEK against a live Vault transit engine (`VaultKmsIntegrationTest`, gated) | ✅ DEK wrapped by the KEK (`vault:v1:…`), KEK non-exportable; encrypt/decrypt correct; app never holds the KEK |
| **KMS rotation coexistence** | encrypt under `kms-1`, rotate to `kms-2`, decrypt both — incl. simulated restart | ✅ both keyIds decrypt; blind index unchanged; cross-domain (`localv1`) value rejected |
| **IPD admission concurrency** | 12 concurrent admissions to one vacant bed (`IpdAdmissionConcurrencyTest`) | ✅ exactly 1 wins, 11×409, bed OCCUPIED once, one open assignment |
| **IPD transfer concurrency** | 10 concurrent transfers to one target bed (`IpdTransferConcurrencyTest`) | ✅ exactly 1 wins; no bed double-occupied; every admission in exactly one bed (no two-beds/zero-beds); winner's source vacated |
| **IPD flow + immutability + audit** | admit→transfer→discharge; re-discharge/transfer after discharge (`IpdFlowIntegrationTest`) | ✅ occupancy correct; reason encrypted at rest + absent from audit; DISCHARGED immutable (409); all 5 writes audited |
| **IPD RLS** | raw SQL on `ward`/`bed`/`admission`/`bed_assignment`, cross-tenant | ✅ 0 rows read; UPDATE 0 rows; INSERT `WITH CHECK` violation |
| **IPD billing — bed-day arithmetic** | GENERAL→ICU stay, day-counting + per-ward rating (`InpatientChargeCalculatorTest`) | ✅ 3-day GENERAL + 2-day ICU → two lines ₹6000 + ₹16000 (not averaged); ceil/min-1 day rules |
| **IPD billing — taxable GST path** | discharge → auto-draft; issue a mixed (taxable beds + exempt) invoice (`IpdBillingFlowIntegrationTest`) | ✅ 2 TAXABLE bed lines; **CGST/SGST computed** (first non-zero split); mixed total = lineTotal+CGST+SGST |
| **IPD billing idempotency** | 10 concurrent + redelivered `createDraftFromAdmission` (`IpdBillingIdempotencyTest`) | ✅ exactly one inpatient invoice (`unique(admission_id)`) |
| **Pharmacy overselling race** | 12 concurrent dispenses of the last 5 units (`PharmacyDispenseConcurrencyTest`) | ✅ exactly 5 dispensed, 7×409, stock = 0 (**never negative**), 5 dispense rows |
| **Pharmacy flow + taxable billing + PII** | add medicine→receive→dispense→auto-draft→issue (`PharmacyFlowIntegrationTest`) | ✅ TAXABLE line (3×₹15=₹45), CGST/SGST split, stock 100→97, 4 writes audited, **0 audit rows leak the Rx sentinel** |
| **Pharmacy RLS** | raw SQL on `medicine`/`stock`/`dispense`/`dispense_record`/`stock_receipt`, cross-tenant | ✅ 0 rows read; UPDATE 0 rows; INSERT `WITH CHECK` violation |
| **Lab flow + EXEMPT billing + audit-on-read** | order→auto-draft→collect→result→report→amend→view (`LabWorkflowIntegrationTest`) | ✅ EXEMPT line auto-drafted (₹300, 0 GST), issues; REPORTED immutable; amendment appended; `LAB_RESULT_VIEWED` audited; 8 write types audited |
| **Lab result encryption + no-PII** | raw SQL on `lab_result` + both sinks (`LabWorkflowIntegrationTest`) | ✅ `result_value` is `enc:…` at rest; result sentinel in **0** `audit_log` + **0** `event_publication` rows |
| **Lab result-transition race** | 12 concurrent `resultOrder` on one order (`LabConcurrencyTest`) | ✅ exactly 1 wins, 11×409, order RESULTED, exactly 1 result set persisted |
| **Lab billing idempotency** | 12 concurrent + redelivered `createDraftFromLabOrder` (`LabConcurrencyTest`) | ✅ exactly one lab invoice (`unique(lab_order_id)`) |
| **Lab RLS** | raw SQL on `lab_test`/`lab_order`/`lab_order_item`/`lab_result`, cross-tenant | ✅ 0 rows read; UPDATE 0 rows; INSERT `WITH CHECK` violation |
| **Bed-day tariff RLS** | raw SQL on `bed_day_tariff`, cross-tenant | ✅ 0 rows read; UPDATE 0 rows; INSERT `WITH CHECK` violation |
| **OpenAPI client generation (ADR-0027)** | `springdoc` serves `/v3/api-docs`; `openapi-typescript` generates the typed client; `tsc` typechecks + `vite build` | ✅ spec exposes every op incl. patient list/detail; app typechecks & builds clean |
| **Frontend slice — browser (ADR-0027)** | login on `sunrise` (dev tenant header) → register patient → list → exact-phone search → open detail, against the running edge | ✅ each step renders; new patient found via blind-index search; no console errors |
| **Frontend error states (ADR-0027)** | blank name; no/expired token; wrong-facility/role | ✅ 400 shows on the field; 401 → `/login`; 403 authorized-message + register button RBAC-gated |
| **Scheduling slice — browser (ADR-0027)** | availability day view → book an open slot for a patient (reused patient search) → slot flips BOOKED → patient detail Appointments wired | ✅ full flow renders; provider/patient names resolved cross-feature; no console errors |
| **Booking 409 conflict — UI recovery (ADR-0014/0027)** | open the book dialog, race a real concurrent booking of the same slot via API, then confirm | ✅ "slot was just taken" + day auto-refreshes + "pick another slot" (recoverable, not a dead error) |
| **Scheduling RBAC (UI + API)** | NURSE views the schedule; NURSE books | ✅ GET slots 200; POST book 403; Book action hidden for non-booking roles |

> The KMS test is **gated off by default** (dev/CI use LocalDev). Run it against a real local Vault:
> `docker compose up -d vault` then `./gradlew :app:test -PexternalDb=true -PdbUrl=… -PkmsTest=true
> -PvaultAddr=http://localhost:8200 -PvaultToken=root --tests '*VaultKmsIntegrationTest'`.

Run it: see [README](README.md#running-the-platform-spine-v01).

## Findings that needed a real decision (Step 7)

1. **`SET LOCAL` can't run in the connection provider (ADR-0005 wording).** A
   `MultiTenantConnectionProvider` runs at connection *checkout*, before the transaction is open, so
   `SET LOCAL` there is a no-op. Implemented as session-scoped `set_config(..., false)` **+ reset on
   release** instead (safe with pooling). *Decision for you: ratify this deviation in ADR-0005.*
   **Now validated by tests** (`PoolSafetyIntegrationTest`, pool size 1): an unset/empty GUC is
   fail-closed (0 rows, not open), and a connection reused after an exception mid-transaction comes
   back with a blank GUC — no stale tenant leaks into the next checkout. The reset strategy holds.

2. **Async event listeners need the tenant on the connection, and lazy acquisition isn't enough.**
   Opening the listener's transaction acquires its connection *before* the method body runs, so
   setting `TenantContext` inside the listener is too late — the first attempt hit
   `new row violates row-level security policy` on the audit insert. **RLS correctly blocked a write
   with no tenant set** — the guarantee working as intended. Fix: the audit listener binds the tenant
   directly onto its transaction's connection via Hibernate `doWork` + transaction-local `set_config`
   before writing. ADR-0005 already anticipated "listeners outside a web request must set
   app.current_tenant explicitly"; this is that, made concrete. *No ADR change needed, but worth
   knowing it applies to every future async writer.*

3. **Modulith event-registry DDL is created by Flyway, not auto-init.** The app role is least-privilege
   (no DDL), so `event_publication` is created in the V1 migration. That DDL is **coupled to the Spring
   Modulith version** in `gradle/libs.versions.toml` — re-sync it on upgrade.

## What is explicitly NOT built yet

> **Consolidated checklist:** [`docs/PRE_LAUNCH_BLOCKERS.md`](docs/PRE_LAUNCH_BLOCKERS.md) sweeps every
> ADR into one place — hard blockers (CA / DLT / Meta / DPDP-legal sign-offs), engineering pre-launch
> gaps, known v1 limitations, and deferred scope. The summary below is per-slice; that doc is the index
> to re-read before a pilot. Keep them in sync when a blocker closes.

Everything except the spine + one slice:

- **Auth is real (ADR-0012 + ADR-0013)** — subdomain-resolved tenant, JWT login + resource-server
  verification, host↔JWT cross-check, RBAC/ABAC on the patient endpoint, enumeration-safe login. Still
  deferred: **MFA, enterprise SSO, refresh tokens, logout/revocation, password reset, self-registration**;
  **wildcard DNS + TLS** for real subdomain rollout (ADR-0013 deployment note, before first customer);
  signing key is ephemeral (dev), production needs a secret manager + rotation.
- **No Facility/Department aggregates** — modelled as scoping columns per §6.1, not built as entities.
- **Scheduling** has its first slice (availability + booking, ADR-0014, now fully audited); cancellation,
  rescheduling, recurring rules, waitlisting, type/duration variance, and no-show prediction are deferred.
- **Lead/Growth** has its first slice (capture → convert, ADR-0015); fuzzy patient matching, lead
  scoring, and family linking are deferred. Patient scope itself is unchanged (no family/timeline — ADR-0001).
- **Encounter + Billing** have their slice (money loop ADR-0016 + **GST tax invoicing ADR-0017**). The
  GST *structure* is built, but **CA sign-off on HSN/SAC + rates + exemptions is mandatory before real
  invoicing** (ADR-0017). Deferred: e-invoicing/IRN+QR, IGST, credit/debit notes, insurance/claims,
  estimates/packages, refunds, gateway, amendments, pharmacy/lab-off-prescription.
- **Communication** has its slice (SMS/WhatsApp, ADR-0018): provider abstraction (logging stub default),
  manual Lead follow-up + automated appointment reminders (idempotent), consent gate, send-window
  guard. **Real sending is blocked by TRAI DLT + WhatsApp registration** (pre-launch, not code). Deferred:
  delivery webhooks, inbound/two-way, campaigns/broadcast, template-authoring UI, email.
- **Consent Management** has its slice (DPDP purpose-based consent, ADR-0019): per-`(subject,purpose)`
  append-only records, staff capture/withdrawal, Communication gates on it; `do_not_contact` removed. The
  gate is opt-out-preserving (strict opt-in deferred). **Not a complete DPDP program — legal review
  required**; distinct from **ABDM Consent Manager** (health-record sharing, deferred/separate). Deferred:
  self-service portal, data-principal-rights handling, grievance workflow, notice-content management.
- **PII/PHI field encryption is built (ADR-0020) + audit/event shadow-copy closed (ADR-0021) + KMS
  envelope provider built (ADR-0022)** — names/phones/clinical free-text/invoice recipient are
  AES-256-GCM-encrypted at rest with a phone blind index and in-place migration; clinical reads are
  audited; PII no longer leaks into `audit_log`/`event_publication`; and a production `VaultKeyProvider`
  does real envelope encryption + key rotation (proven vs. live Vault). Still open: the **cloud KMS
  client** (AWS/GCP — a deploy-time swap), **automated rotation scheduling** + bulk re-encryption, and
  **TDE** at the infra layer — see B3 in `docs/PRE_LAUNCH_BLOCKERS.md`.
- **IPD / bed management (ADR-0023) + IPD billing (ADR-0024)** — wards/beds, admission/transfer/discharge
  with proven occupancy concurrency, and discharge → auto-drafted **taxable bed-day invoice** on the
  existing billing rail. Deferred: interim/daily-accrual billing, package/pharmacy/lab charges during stay,
  insurance/TPA claims, nursing notes/vitals, ICU/OT workflows, occupancy dashboards, ward-transfer approvals.
- **Pharmacy (ADR-0025)** — medicine catalog + on-hand stock, dispensing against an encounter's free-text Rx
  (by reference, no parsing), dispensed items auto-drafting a **taxable** medicine invoice; overselling
  impossible under real concurrency (atomic conditional decrement + `CHECK(quantity>=0)`), new PHARMACIST role
  with prescribe/dispense separation. **Deferred — and v1 is NOT safe for real dispensing until these land:**
  batches/expiry/FEFO, structured e-prescribing, supplier/PO/procurement, stock-take/reorder/returns, and — a
  **hard pre-launch blocker** — **drug-interaction/allergy checking + controlled-substance register/scheduling**.
- **Lab (ADR-0026)** — orderable-test catalog, doctor-raised orders from an encounter, a versioned
  collect→result→report lifecycle (REPORTED immutable, corrections appended), and ordered tests auto-drafting
  an **EXEMPT** invoice at order time; result values encrypted + kept out of events/audit + read-audited; new
  LAB_TECHNICIAN role with order/fulfil separation. **Deferred:** analyzer/LIS (HL7) integration, structured
  reference-range/delta-check logic, external-lab send-outs, sample barcoding, panel/profile composition,
  cumulative trending, and — a **patient-safety blocker** — **critical-value alerting / result acknowledgement**.
- **No other reserved-seam contexts** — Analytics, AI, and Radiology/Claims/HR are absent.
- **No broker externalization** — events are in-process Modulith listeners (v1 per ADR-0006);
  Kafka/RabbitMQ is the later step.
- **No staged tenant isolation** (schema-/DB-per-tenant), no read models/CQRS, no FHIR/ABDM.
- **Patient aggregate is trimmed** — no ABHA, family, consent, MRN strategy beyond a demo generator.
- Audit is wired for `PATIENT_REGISTERED` and `USER_CREATED`; other writes aren't audited yet.
