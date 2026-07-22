# Clinova — Architecture & Domain Design (v0.1)

> **Status:** Foundational draft · **Owner:** Founding Eng · **Last updated:** 2026-07-18
>
> This is the canonical architecture document. It governs the code. When code and this
> doc disagree, one of them is a bug — fix the doc in the same PR as the code.

---

## 0. TL;DR for a new engineer

Clinova is a **CRM-first Healthcare Operating System** for **Indian multi-specialty SMB clinics**.
We win by owning the **money-and-front-office loop** — *Lead → Appointment → Visit → Bill → Follow-up* —
better than anyone, then expanding into clinical (EMR), pharmacy, lab, and IPD.

- **Not** an Epic clone. We do not fight incumbents on deep clinical depth on day one.
- **Architecture:** modular monolith (DDD bounded contexts) with an internal event bus and an
  outbox, deployable as one service now, extractable into services later.
- **Multi-tenant:** shared Postgres, `tenant_id` on every row, enforced by **Row-Level Security**.
- **India-native:** ABHA/ABDM interop (FHIR R4 at the boundary), DPDP-compliant consent, WhatsApp-first comms.
- **AI-native:** every state change emits a domain event; AI copilots are *event consumers* that
  propose, humans dispose.

---

## 1. First principles (the decisions we don't relitigate)

| # | Principle | Consequence |
|---|-----------|-------------|
| P1 | **Wedge before platform.** Ship the revenue loop, not 12 modules. | v1 scope is deliberately narrow (§3). |
| P2 | **Modular monolith first.** Bounded contexts with hard seams, one deployable. | No network calls between contexts; in-process events + outbox. |
| P3 | **The database enforces tenancy, not the app.** | Postgres RLS + `tenant_id`. App bugs must not leak data. |
| P4 | **Operational model ≠ interoperability model.** | Our tables are pragmatic; FHIR R4 is a translation layer at the ABDM boundary. |
| P5 | **Everything auditable from commit #1.** | Append-only audit log + consent artifacts are not "later". |
| P6 | **Events are the backbone.** Every meaningful write emits a domain event via the outbox. | Analytics, notifications, and AI are all downstream consumers. |
| P7 | **API-first.** Every capability is an API before it's a screen. | The web app is just the first client; WhatsApp bot and partner APIs are peers. |
| P8 | **Permissions are contextual (RBAC × ABAC).** | Access = role × facility × department × ownership, not role alone. |
| P9 | **AI proposes, humans approve.** No autonomous clinical or financial action. | Every AI output has a human-in-the-loop checkpoint + provenance. |

---

## 2. Context: buyer, market, and what they'll pay for

**Buyer:** owner-operator or practice manager of a 2–8 branch multi-specialty clinic (derma, ortho,
gynae, dental, pediatrics, ENT, etc.). Non-technical. Lives on WhatsApp. Bleeds money on:

1. **Leakage** — enquiries that never convert (Instagram DM, phone, walk-in) with no follow-up.
2. **No-shows** — 20–35% in Indian OPD; no reminders, no waitlist backfill.
3. **Manual billing** — paper/Excel receipts, no package tracking, revenue invisible to the owner.
4. **Zero visibility** — owner can't answer "how many new patients this month, per doctor, per branch?"

**Willingness to pay** is highest where we touch **money and growth**, lowest where we touch clinical
depth (high switching cost, liability, low differentiation for SMB). Hence CRM-first.

**Regulatory reality (India):**
- **DPDP Act 2023** — consent, purpose limitation, data-principal rights, breach notification.
- **ABDM** — ABHA (health ID), Health Information Provider/User roles, consent-artifact-gated data
  exchange over **FHIR R4**. We integrate progressively; not required for v1 billing, required for
  interop credibility and enterprise deals.
- **Payments:** cash + UPI dominate; TPA/insurance and **PMJAY** are a later billing surface.

---

## 3. Product scope

### v1 — "The Revenue Loop" (the wedge we ship first)
Lead capture → Scheduling → Encounter (clinical-lite) → Billing → Follow-up, plus the platform spine.

**In:** Identity/RBAC, Tenant/Org setup, Patient master + family, Lead/funnel, Doctor availability &
appointments, no-show handling, lightweight encounter (vitals + notes + e-prescription),
invoices/packages/payments/refunds, WhatsApp/SMS comms (consent-aware), audit, owner dashboard.

**Out (deliberately):** deep EMR, pharmacy stock, LIS/RIS, IPD/beds/OT, claims/TPA automation,
payroll. These are **named bounded contexts** (§5) with reserved seams — designed-for, not built-yet.

### Expansion order (post-PMF)
Pharmacy → Lab (LIS) → Insurance/TPA + PMJAY claims → Radiology → IPD/Beds/OT → HR/Payroll → Inventory.
Rationale: follow the money and the referral graph; pharmacy + lab are the next revenue captures for
a multi-specialty clinic and reuse the encounter + billing contexts we already own.

---

## 4. C4 architecture views

### 4.1 System Context (L1)

```mermaid
flowchart TB
    subgraph Users
      OWN[Clinic Owner / Manager]
      REC[Receptionist]
      DOC[Doctor]
      NUR[Nurse]
      PAT[Patient]
    end

    CLINOVA([Clinova Platform])

    subgraph External
      WA[WhatsApp Business API<br/>Meta / BSP]
      SMS[SMS / DLT Gateway]
      PAY[Payment Gateway<br/>UPI / Razorpay]
      ABDM[ABDM Gateway<br/>ABHA · HIP/HIU · FHIR R4]
      AI[LLM Provider<br/>Claude Opus 4.8]
    end

    OWN --> CLINOVA
    REC --> CLINOVA
    DOC --> CLINOVA
    NUR --> CLINOVA
    PAT -->|books, pays, chats| CLINOVA

    CLINOVA <-->|reminders, bot| WA
    CLINOVA -->|OTP, alerts| SMS
    CLINOVA <-->|collect, refund| PAY
    CLINOVA <-->|link ID, share records| ABDM
    CLINOVA -->|summaries, coding, scoring| AI
```

### 4.2 Container view (L2)

```mermaid
flowchart LR
    subgraph Client
      WEB[Web App<br/>React SPA]
      BOT[WhatsApp Bot<br/>webhook handler]
      PAPI[Partner API<br/>clients]
    end

    subgraph Edge
      GW[API Gateway / BFF<br/>authN, rate limit, tenant resolve]
    end

    subgraph Core[Clinova Modular Monolith · Java + Spring Boot / Spring Modulith]
      MOD[Bounded-context modules<br/>see §5]
      OBX[(Spring Modulith<br/>event publication registry)]
      REL[Republication<br/>incomplete → retried on restart]
    end

    BUS[[Domain events<br/>in-proc listeners v1 · Kafka/RabbitMQ after externalization]]

    subgraph Async[Event consumers · in-process module listeners in v1;<br/>separate workers after broker externalization]
      NOTIF[Notification listener]
      PROJ[Read-model projectors]
      AIW[AI listener]
      ABDMW[ABDM sync listener]
    end

    PG[(PostgreSQL<br/>tenant_id + RLS)]
    RD[(Redis<br/>cache · rate-limit · optional locks)]
    OBJ[(Object store<br/>S3 · reports/images)]
    OLAP[(Analytics store<br/>read models)]

    WEB --> GW --> MOD
    BOT --> GW
    PAPI --> GW
    MOD --> PG
    MOD --> OBX
    OBX --> REL --> BUS
    BUS --> NOTIF & PROJ & AIW & ABDMW
    PROJ --> OLAP
    MOD --> RD
    MOD --> OBJ
```

> **Edge / BFF** is Spring Cloud Gateway + Spring Security (ADR-0009), not a separate Node service.
> The event box is Spring Modulith's registry-backed outbox (ADR-0006); Redis is **not** on the event
> path — it carries cache, rate-limits, and optional slot-hold locks only.

### 4.3 Component view (L3) — inside a bounded context

Every context is structured the same way (hexagonal / ports-and-adapters), which keeps the codebase
learnable and makes extraction to a service mechanical:

```mermaid
flowchart TB
    API[Inbound adapter<br/>REST controller / event handler]
    APP[Application layer<br/>command & query handlers · use-cases]
    DOM[Domain layer<br/>aggregates · entities · value objects · domain events]
    PORT[Ports<br/>repository · gateway interfaces]
    REPO[Outbound adapters<br/>Spring Data JPA repo · Modulith event publisher · external gateways]

    API --> APP --> DOM
    APP --> PORT
    PORT --> REPO
    DOM -->|emits| APP
```

---

## 5. Domain map — bounded contexts (DDD)

We split by **business capability and rate of change**, not by database table. Solid arrows = runtime
dependency; the relationships name the DDD pattern.

```mermaid
flowchart TB
    subgraph Platform[Platform / Generic subdomains]
      IAM[Identity & Access]
      TEN[Tenant & Org]
      AUD[Audit & Compliance]
      COMM[Communication]
      NOTIF2[Notification]
    end

    subgraph Core[Core subdomains — our differentiators]
      CRM[Patient CRM]
      GROW[Lead / Growth]
      SCHED[Scheduling]
      ENC[Encounter clinical-lite]
      BILL[Billing & Payments]
    end

    subgraph Supporting[Supporting / read-side]
      ANALYT[Analytics & Reporting]
      COPILOT[AI Copilot]
    end

    subgraph Later[Reserved seams — not in v1]
      PHARM[Pharmacy]:::later
      LAB[Lab / LIS]:::later
      CLAIM[Insurance / Claims]:::later
      IPD[IPD / Beds / OT]:::later
      HR[HR / Payroll]:::later
    end

    GROW -->|converts to| CRM
    SCHED -->|for| CRM
    SCHED -->|assigns| IAM
    ENC -->|from appointment| SCHED
    ENC -->|about| CRM
    BILL -->|charges| ENC
    BILL -->|to| CRM
    COMM -->|consent from| CRM
    NOTIF2 --> COMM
    ANALYT -.consumes events.-> Core
    COPILOT -.consumes events.-> Core
    Core --> AUD
    Platform --> AUD
    TEN -->|scopes| IAM

    classDef later fill:#eee,stroke:#bbb,stroke-dasharray:5 5,color:#888;
```

### Context responsibilities & upstream/downstream

| Context | Type | Owns | Key relationship |
|---------|------|------|------------------|
| **Identity & Access (IAM)** | Generic | Users, credentials, sessions, roles, permission checks, MFA | Upstream of everything |
| **Tenant & Org** | Generic | Organization → Facility → Department hierarchy, config, feature flags | Scopes IAM & all data |
| **Patient CRM** | **Core** | Patient master, family links, demographics, ABHA link, consent state | Downstream: Scheduling, Encounter, Billing |
| **Lead / Growth** | **Core** | Leads, sources/campaigns, funnel stages, attribution, conversion | Converts into Patient CRM |
| **Scheduling** | **Core** | Doctor availability, slot inventory, appointments, waitlist, no-show | Depends on IAM (doctor), CRM (patient) |
| **Encounter (clinical-lite)** | **Core** | Visit, vitals, complaint/notes (SOAP-lite), diagnosis codes, e-prescription | Created from an appointment; charged by Billing |
| **Billing & Payments** | **Core** | Estimates, packages, invoices, line items, payments, refunds, ledger | Anti-corruption layer to payment gateway |
| **Communication** | Generic | Channel adapters (WhatsApp/SMS/email), templates, delivery, consent gating | Consumes events, checks CRM consent |
| **Notification** | Generic | In-app notifications, user preferences, digests | Fed by Communication + events |
| **Audit & Compliance** | Generic | Append-only audit log, consent artifacts, data-subject requests | Written by all; read by admins |
| **Analytics & Reporting** | Supporting | Denormalized read models, KPIs, dashboards | Pure consumer (CQRS read side) |
| **AI Copilot** | Supporting | Summaries, coding suggestions, no-show/risk scores, follow-up nudges | Pure consumer; proposes to humans |

**Anti-corruption layers (ACL):** external systems (payment gateway, WhatsApp BSP, ABDM) are never
modeled directly in our domain. Each sits behind a gateway port + ACL that translates to/from our
ubiquitous language. Swapping Razorpay→Cashfree touches one adapter.

---

## 6. Multi-tenancy model

### 6.1 Tenant hierarchy
```
Organization (the clinic business / chain)  ── tenant_id root
   └── Facility (physical branch)
          └── Department (specialty unit)
```
- `tenant_id` = Organization id. **Every domain row carries it.**
- `facility_id` / `department_id` are *scoping* columns for ABAC, not separate tenants.
- A user belongs to exactly one Organization; roles are granted scoped to facility/department.

### 6.2 Isolation strategy (staged)
| Stage | Model | When |
|-------|-------|------|
| Now | **Shared DB, shared schema**, `tenant_id` + Postgres **RLS** | Default; cheapest, RLS enforces isolation at the engine |
| Later | Shared DB, **schema-per-tenant** for large chains | When a chain demands blast-radius isolation |
| Enterprise | **Dedicated DB/instance** | Regulated enterprise or data-residency contracts |

### 6.3 RLS enforcement (the mechanism P3 depends on)
Every request resolves `tenant_id` at the gateway (from JWT), and the DB session sets it:
```sql
-- once per connection checkout, from a trusted resolver — never from client input directly
SET app.current_tenant = '<org-uuid>';

-- on every tenant-scoped table
ALTER TABLE appointment ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON appointment
  USING (tenant_id = current_setting('app.current_tenant')::uuid);
```
Application code *also* filters by tenant, but RLS is the backstop: a missing `WHERE tenant_id`
in app code cannot leak cross-tenant data. Connection pooling uses a role that cannot `BYPASSRLS`.

---

## 7. Identity, RBAC × ABAC

Healthcare access is contextual: a doctor sees *their* patients at *their* facility, a receptionist
sees the front desk of *one* branch, an owner sees everything in the org.

**Access decision = `role.permissions` ∩ `scope(facility, department)` ∩ `relationship(ownership)`.**

```
Permission  := action:resource         e.g. "appointment:read", "invoice:refund"
Role        := set of Permissions      e.g. Receptionist, Doctor, Nurse, Billing, Owner, OrgAdmin
Assignment  := (user, role, scope)     scope = org | facility | department
Policy(ABAC):= additional predicates   e.g. "doctor can read encounter only if encounter.doctor_id = user.id
                                              OR user has 'encounter:read:all' in that facility"
```

Baseline roles (customizable per org): `OrgAdmin`, `Owner/Analytics`, `FacilityManager`,
`Receptionist`, `Doctor`, `Nurse`, `BillingClerk`, `Pharmacist(later)`, `LabTech(later)`.

**Authentication is real (ADR-0012):** a login endpoint issues signed **JWTs**; the API is an OAuth2
**Resource Server** that verifies them. Identity/roles come from **verified token claims**, never from
trusted headers. The RBAC/ABAC split above is enforced concretely: **roles travel in the token**
(RBAC → `hasRole(...)`), while **facility/department/ownership is evaluated per-request against the
resource** (ABAC → the reusable `access` bean in `@PreAuthorize`), never baked into the token as an
authorization outcome. The tenant claim feeds the unchanged ADR-0005 `set_config` RLS binding.

**Tenant identity comes from the request host, not the client (ADR-0013):** requests arrive on a
per-tenant subdomain (`acme.clinova.in`); a pre-auth filter resolves the subdomain slug to a
`tenant_id`. The old client-supplied `tenantId` login field is **retired** — the tenant is now
determined by the routed host (the ingress only admits provisioned subdomains). For an authenticated
request the host-resolved tenant is **cross-checked against the JWT's tenant claim → 403 on mismatch**
(catches token replay across subdomains). Login is **enumeration-safe**: unknown tenant, unknown user,
and wrong password are indistinguishable (identical 401, one bcrypt every time).

Slug→`tenant_id` resolution is the **one deliberate path that reads data without a bound tenant
context**, scoped to a dedicated `clinova_identity` DB role that can read **only** a two-column
`(slug, tenant_id)` view — proven least-privilege by test. (It reads cross-tenant reference data that
isn't RLS-protected by nature; it is not literally bypassing an RLS policy — see ADR-0013.)

**Security posture:** issuer and resource-server are **decoupled** — federating to enterprise SSO is a
config change (`issuer-uri`), not a rearchitecture. **MFA and enterprise SSO are deferred, not built**
(ADR-0012 Revisit). Subdomain rollout needs wildcard DNS + TLS at the edge — flagged in ADR-0013,
revisit before first customer onboarding. Every permission check can be emitted to the audit log on deny.

---

## 8. India-native design (ABDM · DPDP · payments · comms)

### 8.1 ABDM / ABHA (interop, staged)
- **Storage ≠ interop (P4).** We store pragmatic operational rows. At the ABDM boundary we translate
  to **FHIR R4** resources (`Patient`, `Encounter`, `Observation`, `Condition`,
  `MedicationRequest`, `DiagnosticReport`, `DocumentReference`, `Bundle`).
- **ABHA linking:** patient can link ABHA (via ABDM APIs) → stored as a verified identifier on the
  Patient aggregate. Optional in v1, never a blocker to registration.
- **HIP/HIU roles:** we become a Health Information Provider (share records on consent) and User
  (fetch records) *after* PMF. **Consent-artifact-gated**: no data leaves without a matching ABDM
  consent artifact, tied to our own DPDP consent record.

### 8.2 DPDP Act 2023
- **Consent is a first-class aggregate** in Patient CRM: purpose, scope, channel, granted/revoked
  timestamps, versioned notice text. Comms and data-sharing check live consent.
- **Data-principal rights:** access, correction, erasure → served from Audit & Compliance context.
- **Purpose limitation:** events carry the purpose; AI/analytics consumers respect consent scope.

### 8.3 Payments
- UPI + card + cash. Gateway behind an ACL (Razorpay/Cashfree). Cash receipts recorded natively.
- Reconciliation via webhook → `PaymentReceived` event → ledger update (idempotent, see §11).

### 8.4 Communication (WhatsApp-first)
- WhatsApp Business API via a BSP; **DLT-registered** SMS templates (TRAI). All templated,
  consent-checked, and rate-limited. Two-way WhatsApp bot for booking/reminders is a first-class client.

---

## 9. Domain models (core aggregates)

Notation: **(AR)** = aggregate root, `VO` = value object. Aggregates are consistency + transaction
boundaries; cross-aggregate references are by id, and cross-aggregate consistency is **eventual**
via events.

### 9.1 Patient CRM
```
Patient (AR)
  id, tenant_id
  mrn (per-org medical record no., generated)
  name, dob, gender, PhoneNumber(VO), Address(VO)
  abha: AbhaLink(VO){ abhaNumber, abhaAddress, verifiedAt } | null
  familyId | null
  status: active | merged | archived
  createdVia: lead | walkin | referral | online
  --- invariants: unique (tenant_id, phone) soft rule w/ merge; MRN immutable

Family (AR)                       Consent (AR)
  id, tenant_id, headPatientId      id, tenant_id, patientId
  members[]: FamilyLink(VO)         purpose: treatment | marketing | data_sharing
                                    channelScope[], noticeVersion
                                    status: granted | revoked | expired
                                    grantedAt, revokedAt, source
```

### 9.2 Lead / Growth
```
Lead (AR)
  id, tenant_id
  contact: { name, phone, email? }
  source: Source(VO){ channel: instagram|google|walkin|referral|whatsapp, campaignId? }
  stage: new → contacted → qualified → booked → converted | lost
  assignedToUserId, facilityId?
  interestedDept?, notes[]
  convertedPatientId? | lostReason?
  --- emits LeadCaptured, LeadStageChanged, LeadConverted, LeadLost
```

### 9.3 Scheduling
```
DoctorAvailability (AR)             AppointmentSlot (derived inventory)
  id, tenant_id, doctorId,           doctorId, facilityId, start, end,
  facilityId                         status: open | held | booked | blocked
  rules[]: RecurringRule(VO)
  exceptions[]: DateOverride(VO)

Appointment (AR)
  id, tenant_id, patientId, doctorId, facilityId, departmentId
  slot: TimeRange(VO), type: opd|teleconsult|followup|procedure
  status: booked → confirmed → checked_in → in_consult → completed
          | cancelled | no_show
  source: reception | whatsapp | online | followup_auto
  --- invariant: no double-book per doctor/slot (enforced via slot hold + unique index)
  --- emits AppointmentBooked, Confirmed, CheckedIn, Completed, Cancelled, NoShowMarked
```

### 9.4 Encounter (clinical-lite)
```
Encounter (AR)
  id, tenant_id, patientId, doctorId, appointmentId, facilityId
  vitals: Vitals(VO){ bp, pulse, temp, spo2, height, weight, bmi }
  chiefComplaint, notes (SOAP-lite: subjective/objective/assessment/plan)
  diagnoses[]: DiagnosisCode(VO){ system: ICD-10|SNOMED, code, text }
  prescription: Prescription(VO){ items[]: RxItem{ drug, dose, freq, duration, instructions } }
  status: open → signed
  --- signing is immutable + audited; amendments create a new versioned addendum
  --- emits EncounterStarted, PrescriptionIssued, EncounterSigned
```

### 9.5 Billing & Payments
```
Invoice (AR)
  id, tenant_id, patientId, encounterId?, facilityId
  lines[]: InvoiceLine(VO){ item, qty, unitPrice, tax(GST), discount }
  packageId?, Money totals(VO){ gross, discount, tax, net }
  status: draft → issued → partially_paid → paid → void | refunded
  --- emits InvoiceIssued, InvoiceVoided

Payment (AR)                        Package (AR)
  id, tenant_id, invoiceId           id, tenant_id, name, deptId?
  Money amount, method: cash|upi|card  items[], price, validityDays,
  gatewayRef?, status                  sessionsIncluded
  idempotencyKey                     RefundRequest (AR)
  --- emits PaymentReceived            invoiceId, amount, reason, approvedBy
```

---

## 10. ERD (core, physical)

```mermaid
erDiagram
    ORGANIZATION ||--o{ FACILITY : has
    FACILITY ||--o{ DEPARTMENT : has
    ORGANIZATION ||--o{ APP_USER : employs
    APP_USER ||--o{ ROLE_ASSIGNMENT : granted
    ROLE ||--o{ ROLE_ASSIGNMENT : in

    ORGANIZATION ||--o{ PATIENT : owns
    PATIENT ||--o{ CONSENT : has
    FAMILY ||--o{ PATIENT : includes
    LEAD ||--o| PATIENT : converts_to

    PATIENT ||--o{ APPOINTMENT : books
    APP_USER ||--o{ APPOINTMENT : "doctor of"
    APP_USER ||--o{ DOCTOR_AVAILABILITY : defines
    APPOINTMENT ||--o| ENCOUNTER : yields
    ENCOUNTER ||--o{ DIAGNOSIS : records
    ENCOUNTER ||--o| PRESCRIPTION : issues

    ENCOUNTER ||--o{ INVOICE : bills
    PATIENT ||--o{ INVOICE : owes
    INVOICE ||--o{ INVOICE_LINE : contains
    INVOICE ||--o{ PAYMENT : settled_by
    PACKAGE ||--o{ INVOICE_LINE : priced_by

    PATIENT ||--o{ AUDIT_LOG : "subject of"
    APP_USER ||--o{ AUDIT_LOG : actor

    EVENT_PUBLICATION }o--|| ORGANIZATION : "tenant in payload"
```

> Every *domain* table above (except the org root) has `tenant_id uuid not null` + an RLS policy, plus
> `created_at`, `updated_at`, `created_by`, and (for mutable clinical/financial rows) optimistic
> `version`. Soft-delete via `archived_at` for auditable entities; hard delete only via DPDP erasure.
> **`EVENT_PUBLICATION`** is the Spring Modulith registry table (ADR-0006/0011) — framework-managed and
> not a domain aggregate; it stores serialized events whose envelope carries `tenantId`, so it's the one
> exception to the per-row `tenant_id`+RLS rule.

---

## 11. Event-driven backbone

### 11.1 The transactional outbox (P6 mechanism)
Implemented via **Spring Modulith's Event Publication Registry** (ADR-0006/0011) — a framework-native
transactional outbox, not custom machinery. A command mutates the aggregate **and** publishes a domain
event in **one DB transaction**; Modulith persists an `event_publication` row in that same transaction.
Async `@ApplicationModuleListener`s run after commit; a publication is marked *completed* on success and
*republished on restart* if incomplete. This gives *at-least-once* delivery with no dual-write
inconsistency. Consumers are **idempotent** (dedupe on `event_id`).

```mermaid
sequenceDiagram
    participant App as Command Handler
    participant DB as Postgres (aggregate + event_publication)
    participant Reg as Modulith Registry
    participant C as Module Listeners (notif/proj/ai/abdm)

    App->>DB: BEGIN; save aggregate; publish event → insert event_publication; COMMIT
    Reg->>C: dispatch after commit (async, at-least-once)
    Note over C: idempotent by event_id
    C-->>Reg: on success → mark publication completed
    Note over Reg: incomplete publications retried / republished on restart
```

> **Scale-out:** when throughput/replay/cross-service delivery demands it, Spring Modulith **event
> externalization** publishes to Kafka/RabbitMQ (Spring Cloud Stream) and listeners can become separate
> worker processes — a config/adapter change, not a redesign (ADR-0006 *Revisit When*).

### 11.2 Event envelope (standard for every event)
```json
{
  "eventId": "uuid",
  "eventType": "scheduling.AppointmentBooked",
  "eventVersion": 1,
  "occurredAt": "2026-07-18T09:00:00Z",
  "tenantId": "uuid",
  "facilityId": "uuid",
  "actor": { "userId": "uuid", "role": "Receptionist" },
  "correlationId": "uuid",
  "causationId": "uuid",
  "purpose": "treatment",
  "payload": { }
}
```

### 11.3 Event catalog (v1)
| Event | Emitted by | Notable consumers |
|-------|-----------|-------------------|
| `growth.LeadCaptured` | Lead/Growth | Comms (welcome), Analytics, AI (routing) |
| `growth.LeadConverted` | Lead/Growth | CRM (create patient), Analytics |
| `crm.PatientRegistered` | Patient CRM | Comms, Analytics, ABDM (link prompt) |
| `crm.ConsentGranted` / `crm.ConsentRevoked` | Patient CRM | Comms (gate), Audit |
| `scheduling.AppointmentBooked` | Scheduling | Comms (confirm+reminder), AI (no-show score), Analytics |
| `scheduling.AppointmentNoShowMarked` | Scheduling | Comms (rebook), AI (model feedback), Analytics |
| `encounter.EncounterSigned` | Encounter | Billing (charge trigger), AI (summary/coding), Analytics |
| `encounter.PrescriptionIssued` | Encounter | Comms (send Rx), Pharmacy(later) |
| `billing.InvoiceIssued` | Billing | Comms (payment link), Analytics |
| `billing.PaymentReceived` | Billing | Comms (receipt), Analytics, Ledger |
| `comms.MessageDelivered/Failed` | Communication | Notification, Analytics |

Events are **versioned**; schema changes are additive; a schema registry validates in CI.

---

## 12. API-first specifications (samples)

REST + JSON, resource-oriented, tenant implicit from JWT. Idempotency keys on all money-moving and
booking POSTs. Cursor pagination. Problem+JSON errors. OpenAPI is the source of truth (`/docs`).

```http
# Book an appointment (idempotent)
POST /v1/appointments
Authorization: Bearer <jwt>          # carries tenant, user, roles
Idempotency-Key: 7f3c...             # dedupe retries
Content-Type: application/json
{
  "patientId": "uuid",
  "doctorId": "uuid",
  "facilityId": "uuid",
  "departmentId": "uuid",
  "slot": { "start": "2026-07-20T10:00:00+05:30", "end": "2026-07-20T10:15:00+05:30" },
  "type": "opd",
  "source": "reception"
}
→ 201 Created
{ "id": "uuid", "status": "booked", "slot": {...}, "_links": { "confirm": "...", "cancel": "..." } }
→ 409 Conflict  { "type": "slot-unavailable", "title": "Doctor slot no longer open" }

# Capture a lead (also the WhatsApp bot & web form target)
POST /v1/leads
{ "contact": {"name":"...","phone":"+9198..."}, "source": {"channel":"instagram","campaignId":"..."},
  "interestedDept": "dermatology" }

# Sign an encounter (immutable; triggers billing + AI)
POST /v1/encounters/{id}:sign
→ 200 { "status": "signed", "signedAt": "...", "version": 3 }

# Record a payment (idempotent, ACL to gateway or cash)
POST /v1/invoices/{id}/payments
{ "amount": {"currency":"INR","value":50000}, "method": "upi", "gatewayRef": "..." }

# Owner KPI read model (CQRS read side)
GET /v1/analytics/overview?facilityId=..&from=2026-07-01&to=2026-07-31
→ 200 { "newPatients": 214, "revenue": {...}, "noShowRate": 0.18, "byDoctor": [...] }
```

**API conventions:** semantic versioning in the path (`/v1`), `:action` suffix for non-CRUD
commands, `ETag`/`If-Match` for optimistic concurrency on clinical & financial resources,
scopes enforced by the gateway before the handler runs.

---

## 13. Key sequence flows

### 13.1 Lead → Booked → Visit → Paid (the wedge, end to end)
```mermaid
sequenceDiagram
    actor P as Patient
    participant BOT as WhatsApp Bot
    participant G as Growth
    participant CRM as Patient CRM
    participant S as Scheduling
    participant E as Encounter
    participant B as Billing
    participant C as Comms

    P->>BOT: "Want a derma appointment"
    BOT->>G: POST /leads
    G-->>C: LeadCaptured → welcome msg (consent-gated)
    P->>BOT: confirms slot
    G->>CRM: convert → PatientRegistered
    BOT->>S: POST /appointments (idempotent)
    S-->>C: AppointmentBooked → confirm + T-24h reminder scheduled
    Note over S: reminder job set; no-show score computed by AI
    P->>S: check-in at desk (CheckedIn)
    S->>E: encounter created from appointment
    E->>E: vitals + notes + Rx; :sign (immutable)
    E-->>B: EncounterSigned → draft invoice from package/tariff
    B->>P: InvoiceIssued → UPI payment link (Comms)
    P->>B: pays; gateway webhook → PaymentReceived (idempotent)
    B-->>C: receipt + follow-up in 14 days scheduled
```

### 13.2 No-show handling with waitlist backfill
```mermaid
sequenceDiagram
    participant S as Scheduling
    participant AI as AI Copilot
    participant C as Comms
    participant W as Waitlist

    Note over S: T-2h before slot, patient not confirmed
    S->>AI: no-show risk score
    AI-->>S: 0.72 (high)
    S->>C: escalated reminder (WhatsApp + call prompt to reception)
    alt patient no-shows
      S->>S: mark NoShow (AppointmentNoShowMarked)
      S->>W: offer freed slot to next waitlisted patient
      W->>C: "slot opened, book now?"
    end
```

---

## 14. Security & compliance

| Layer | Control |
|-------|---------|
| Transport | TLS 1.2+ everywhere; HSTS |
| At rest | **App-level AES-256-GCM field encryption on PII/PHI — built (ADR-0020)**; **KMS envelope provider (Vault transit) with key rotation — built + proven (ADR-0022)**, KEK never leaves the KMS. Cloud KMS client + TDE/object-store encryption remain deploy-time items |
| Tenancy | RLS backstop (§6.3); no `BYPASSRLS` role in app path |
| AuthN | JWT (short-lived) + refresh; MFA for admin/billing; SSO (enterprise) |
| AuthZ | RBAC × ABAC (§7); deny-by-default; gateway-enforced scopes |
| Audit | Append-only, immutable audit log; clinical-record **reads** audited (ADR-0020); **no PII/PHI plaintext in audit snapshots or event payloads — ADR-0021** (proven in both `audit_log` and `event_publication`) |
| Consent | DPDP consent aggregate gates comms + data sharing; ABDM consent artifacts gate interop |
| PII/PHI | Data classification tags; purpose propagated through events; least-privilege access |
| Secrets | KMS/secret manager; no secrets in code or env dumps |
| Breach | Detection hooks on audit anomalies; DPDP breach-notification runbook |
| Supply chain | Dependency scanning, SBOM, signed builds |

**Threat-model discipline:** every new context ships with a mini STRIDE pass and abuse-case tests
(e.g., cross-tenant read attempt must fail at RLS *and* app *and* return 404-not-403).

---

## 15. AI-native architecture

AI is not a feature bolted on; it's a **consumer tier** over the event backbone. Every AI capability
is: *(event/trigger) → retrieve context (tenant-scoped, consent-checked) → model call → structured
proposal → human approval → write-back as a first-class action (audited)*.

| Capability | Trigger | Human checkpoint |
|-----------|---------|------------------|
| Clinical note summarization | `EncounterSigned` | Doctor reviews before it's saved to timeline |
| Coding assist (ICD-10/SNOMED) | Encounter draft | Doctor accepts/edits codes |
| No-show prediction | `AppointmentBooked` + history | Drives reminder intensity, not cancellation |
| Patient risk / follow-up nudge | Post-encounter | Care-coordinator queue |
| Lead scoring / routing | `LeadCaptured` | Suggests owner; reception can override |
| Owner copilot (NL analytics) | On-demand query | Read-only over analytics read models |

**Guardrails:** models are given only tenant-scoped, consent-permitted context; no PHI leaves without
a data-processing agreement with the provider; every AI output stores prompt/version/provenance for
audit; latest Claude models (Opus 4.8) with structured tool-use and human-in-the-loop by default (P9).

---

## 16. Tech stack & key decisions (full records: [`adr/`](adr/README.md))

Each decision below has a full ADR — context, alternatives weighed, consequences, and a concrete
revisit trigger. This table is a pointer, not the source of truth; read the ADR before acting on one.

| ADR | Decision | Choice | One-line rationale |
|-----|----------|--------|--------------------|
| [0001](adr/0001-v1-scope-revenue-loop.md) | v1 scope | Revenue Loop first; defer the rest as reserved seams | Wedge before platform; runway spent on a validated bet |
| [0002](adr/0002-modular-monolith.md) | Architecture style | Modular monolith (DDD) → services later | Hard seams without distributed-systems tax; extractable |
| ~~[0003](adr/0003-backend-nestjs.md)~~ | ~~Backend~~ | ~~TypeScript + NestJS~~ | **Superseded by [0011](adr/0011-backend-java-spring-boot.md)** |
| [0004](adr/0004-postgresql-datastore.md) | Primary datastore | PostgreSQL | Relational integrity + RLS + outbox in one store |
| [0005](adr/0005-multitenancy-rls.md) | Multi-tenancy | Shared-schema + RLS, staged to isolation | Engine-enforced isolation now; Hibernate multi-tenancy sets the session var |
| [0006](adr/0006-transactional-outbox-eventing.md) | Eventing | Transactional outbox via **Spring Modulith registry** → broker later | No dual-write; framework-native outbox; in-proc listeners v1 |
| [0007](adr/0007-cqrs-read-models.md) | Read side | CQRS read models projected from events | Owner analytics without hammering OLTP |
| [0008](adr/0008-fhir-abdm-boundary.md) | Interop model | FHIR R4 at the ABDM boundary only (**HAPI FHIR**) | Operational model stays pragmatic (P4) |
| [0009](adr/0009-react-spa-bff.md) | Frontend | React SPA + Spring-edge BFF; design system | WhatsApp bot & partner API are peer clients |
| [0010](adr/0010-ai-event-consumer.md) | AI | Event-consumer tier, human-in-the-loop | AI-native without autonomy risk (P9) |
| [0011](adr/0011-backend-java-spring-boot.md) | **Backend** | **Java 21 + Spring Boot 3.5 · Gradle · Spring Modulith** | Supersedes 0003; HAPI FHIR, verified modules + native outbox, virtual threads |

> **Redis** (cache, rate-limits, optional slot-hold locks) is part of the stack but is *not* a
> standalone ADR — a low-stakes, reversible infra choice, recorded within ADR-0005. It is **no longer on
> the event path**: ADR-0006's outbox is Spring Modulith's registry, not a Redis queue.
>
> ✅ The §4.2 "in-proc bus vs. separate workers" inconsistency is **resolved** by the stack switch:
> v1 consumers are in-process Spring Modulith listeners; separate worker processes arrive only after
> broker externalization (ADR-0006). §4.2 has been updated to match.

---

## 17. Non-functional requirements & scale path

- **Availability:** 99.9% v1; clinic hours are the peak — design for burst at 9–11am and 5–8pm.
- **Latency:** p95 < 300ms for booking/billing reads; async for comms/AI.
- **Scale path:** vertical Postgres → read replicas → per-tenant schema for whales → extract
  hot contexts (Scheduling, Comms) to services behind the same event contracts.
- **Data residency:** India region by default (DPDP-friendly); pluggable per enterprise contract.
- **Observability:** structured logs w/ `correlationId`, metrics, traces; per-tenant SLOs.
- **Backups/DR:** PITR on Postgres; documented RPO/RTO; restore drills.

---

## 18. Testing strategy

| Level | Focus |
|-------|-------|
| Unit | Domain invariants (no double-book, invoice totals, consent gating) — pure, fast |
| Integration | Repositories + RLS (a test that a cross-tenant query returns nothing) |
| Contract | Event schemas (producer/consumer) + OpenAPI; break the build on incompatible change |
| E2E | The wedge flow (§13.1) through the API and the WhatsApp bot |
| Security | Abuse cases: cross-tenant access, permission escalation, consent bypass |
| Load | Booking/billing burst at clinic-hour peaks |
| AI eval | Golden sets for summarization/coding; human-agreement metrics; no-show model AUC tracking |

**Tooling (ADR-0011):** **JUnit 5** + **Mockito** for unit tests; **Testcontainers** (real Postgres,
not H2) for integration tests so RLS, Hibernate multi-tenancy, and the Spring Modulith event registry
are exercised against the actual engine; **Spring Modulith `@ApplicationModuleTest`** for per-module
slices and `ApplicationModules.verify()` in CI to break the build on bounded-context boundary
violations; **REST Assured / `MockMvc`** for API tests; **Pact** (or Spring Cloud Contract) for event
and OpenAPI contract tests.

**Non-negotiable tests from day one:** RLS isolation test (cross-tenant query returns nothing, run on
real Postgres via Testcontainers), outbox idempotency test, consent-gate test, and the Modulith
boundary-verification test.

---

## 19. Risks & open questions

1. **Clinical-lite scope creep** — doctors will push for full EMR. Hold the line; expose an
   interop path (ABDM) instead of building depth prematurely.
2. **WhatsApp/DLT template friction** — approval latency; pre-register a template library.
3. **ABDM sandbox maturity & timelines** — treat interop as staged, never a v1 blocker.
4. **Cash reconciliation** — a lot of Indian SMB revenue is cash; the ledger must model it natively.
5. **Data migration** — clinics arrive with Excel/legacy; a great importer is a sales weapon, plan for it.
6. **Pricing model** — per-seat vs per-location vs %-of-collections (Athena-style). Decide before GTM.
7. **Patient identity resolution** — dedupe/merge across phone-number reuse and family sharing.

---

## 20. What's next (proposed build order)

1. ✅ **Platform spine:** Tenant/Org + IAM + RLS + audit + Modulith event registry (built & proven — `SPINE.md`).
2. ✅ **Auth:** JWT + subdomain tenant resolution + RBAC/ABAC (ADR-0012/0013, built).
3. ✅ **Scheduling** — first slice built: provider availability → book an OPEN slot with proven
   no-double-booking under real concurrency (ADR-0014), on the same event/audit/RLS rails. Now fully
   audited (provider/slot creation included). Deferred: cancellation, rescheduling, recurring rules,
   waitlisting, type/duration variance, no-show prediction.
4. ✅ **Lead / Growth** — first slice built (ADR-0015): capture → status/contact-log → convert into the
   existing thin Patient (exact-phone dedupe), on the same rails. Patient scope unchanged (ADR-0001).
5. ✅ **Encounter + Billing** — the money loop closed (ADR-0016): doctor completes a minimal encounter →
   auto-DRAFT invoice → front-desk issues it and records payment to PAID.
6. ✅ **GST tax invoicing** (ADR-0017): an ISSUED invoice is now a structurally correct GST tax invoice —
   facility GSTIN, gap-free per-GSTIN/FY numbering, CGST/SGST (intra-state). **CA sign-off on HSN/SAC +
   rates + exemptions is mandatory before real invoicing.** Deferred: e-invoicing/IRN+QR, IGST, credit/
   debit notes, insurance/claims.
7. ✅ **Communication (SMS/WhatsApp)** (ADR-0018): swappable `MessageProvider` (logging stub default),
   manual Lead follow-up + automated appointment reminders (unique-constraint idempotency — exactly once),
   consent gate, send-window guard. **TRAI DLT + WhatsApp template registration is a pre-launch
   blocker before real delivery.** Deferred: delivery webhooks, inbound/two-way, campaigns, email.
8. ✅ **Consent Management (DPDP)** (ADR-0019): purpose-based append-only `ConsentRecord`s (marketing vs
   treatment), derive-latest, staff capture/withdrawal — replaces and removes the `do_not_contact` flag
   (migrated, then dropped); Communication now gates on real per-purpose consent. Gate is opt-out-preserving
   (strict opt-in deferred). **Distinct from ABDM Consent Manager (health-record sharing — deferred, separate).
   Legal review required** before relying on this as DPDP compliance. Deferred: self-service portal, formal
   data-principal-rights handling, grievance workflow, notice-content management.
9. ✅ **PII/PHI field encryption at rest** (ADR-0020) **+ audit/event PII minimization** (ADR-0021)
   **+ KMS envelope provider with rotation** (ADR-0022): AES-256-GCM on names/phones/clinical free-text/
   invoice recipient, phone blind index (dedupe preserved), in-place backfill; clinical reads audited;
   **no PII plaintext in `audit_log` or `event_publication`**; and a production `VaultKeyProvider` (KEK in
   the KMS, cached wrapped DEK, real rotation) proven against live Vault. Complementary to RLS. Closes B3
   (residual: cloud KMS client, automated rotation, TDE). See `docs/PRE_LAUNCH_BLOCKERS.md`.
10. ✅ **IPD / bed management** (ADR-0023) — the first Hospital-OS module: wards/beds, admission, transfer,
    discharge, modelling continuous occupancy with proven concurrency (versioned bed transitions + active-
    assignment uniqueness), atomic transfers, immutable discharge, a new NURSE role, and an encrypted
    admission reason. **+ IPD billing (ADR-0024):** discharge auto-drafts a **taxable bed-day invoice** on
    the existing billing rail (per-ward-type tariff, first real CGST/SGST exercise, idempotent).
11. ✅ **Pharmacy** (ADR-0025) — closes the prescription loop: medicine catalog + on-hand stock, dispensing
    against an encounter's free-text Rx (by reference, no parsing), and dispensed items auto-drafting a
    **taxable** medicine invoice on the existing billing rail. Overselling is impossible under real
    concurrency (atomic conditional decrement + `CHECK(quantity>=0)`, proven); a new PHARMACIST role
    enforces prescribe/dispense separation. **Batches/expiry, e-prescribing, drug-interaction/allergy
    checking, and controlled-substance registers are deferred — the last two are a hard pre-launch blocker.**
12. ✅ **Lab** (ADR-0026) — closes the diagnostics loop: a doctor orders tests against an encounter, a
    LAB_TECHNICIAN collects/results/reports through a versioned status lifecycle (REPORTED is immutable;
    corrections are appended), and ordered tests auto-draft an **EXEMPT** invoice (diagnostic-services
    exemption — the contrast with taxable medicines) at order time. Result values are **encrypted at rest,
    kept out of events/audit, and read-audited** (`LAB_RESULT_VIEWED`) — the strongest application of
    ADR-0020/0021. A new LAB_TECHNICIAN role enforces order/fulfil separation. **Analyzer/LIS integration,
    structured reference ranges, and — a patient-safety blocker — critical-value alerting are deferred.**
13. **Patient CRM depth** (family, timeline) + **Owner analytics**.
14. **AI copilots** (no-show scoring first — it's measurable ROI).

> ✅ ADRs 0001–0026 are written in full under [`adr/`](adr/README.md). Spine + auth + Scheduling,
> Lead/Growth, the Encounter→Billing money loop with GST tax invoicing, Communication (SMS/WhatsApp),
> Consent Management (DPDP), PII/PHI field encryption, audit/event PII minimization, the KMS envelope
> provider, IPD/bed management **with inpatient billing**, the **Pharmacy** dispensing→billing loop, and the
> **Lab** ordering→results→billing loop are working, tested code — see `SPINE.md`.
```
