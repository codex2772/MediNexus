# Architecture Decision Records (ADRs)

Each ADR captures one significant, hard-to-reverse decision: the constraint that forced it, the
decision, the alternatives we genuinely weighed, the consequences we're accepting, and the concrete
trigger that would make us reopen it. They are numbered in dependency order — ADR-0001 (scope) is the
most foundational; the rest are the technical spine that serves it.

> ADRs record *mechanism* decisions. They deliberately do **not** relitigate the 9 first-principles
> in [`../README.md` §1](../README.md) — those are settled constraints the ADRs operate under (e.g.
> P3 "the DB enforces tenancy" is a given; ADR-0005 decides *how*).

| # | Decision | Status | One-line |
|---|----------|--------|----------|
| [0001](0001-v1-scope-revenue-loop.md) | v1 Scope — ship the Revenue Loop, defer the rest as reserved seams | Accepted | Wedge before platform: build the money loop, defer deep EMR/pharmacy/lab/claims/IPD/HR as named-but-unbuilt contexts |
| [0002](0002-modular-monolith.md) | Modular monolith with DDD bounded contexts | Accepted | Hard internal seams without distributed-systems tax; extractable later |
| [0003](0003-backend-nestjs.md) | ~~TypeScript + NestJS backend~~ | **Superseded by [0011](0011-backend-java-spring-boot.md)** | Retained as historical record; do not edit content |
| [0004](0004-postgresql-datastore.md) | PostgreSQL as primary operational datastore | Accepted | Relational integrity + engine-level RLS + transactional outbox in one store |
| [0005](0005-multitenancy-rls.md) | Shared-schema multi-tenancy via Row-Level Security | Accepted | Engine-enforced isolation; Hibernate multi-tenancy sets `app.current_tenant` per tx |
| [0006](0006-transactional-outbox-eventing.md) | Transactional outbox as the event backbone | Accepted | Atomic state-change + event via **Spring Modulith registry**; in-proc listeners v1, broker later |
| [0007](0007-cqrs-read-models.md) | CQRS read models for analytics | Accepted | Cross-context dashboards without OLTP contention or boundary violations |
| [0008](0008-fhir-abdm-boundary.md) | FHIR R4 only at the ABDM boundary | Accepted | Translation layer (**HAPI FHIR**), never the storage/domain model |
| [0009](0009-react-spa-bff.md) | React SPA with a Backend-for-Frontend | Accepted | Rich internal tool; BFF folded into the **Spring edge**; peer clients over one API |
| [0010](0010-ai-event-consumer.md) | AI as an event-consumer tier, human-in-the-loop | Accepted | AI proposes off the critical path; humans approve; P9 enforced by architecture |
| [0011](0011-backend-java-spring-boot.md) | Java + Spring Boot as the backend stack | Accepted | **Java 21 · Spring Boot 3.5 · Gradle · Spring Modulith**; supersedes 0003 |
| [0012](0012-authentication-jwt.md) | Authentication — JWT issuance and verification | Accepted | Self-issued JWT now, standard OAuth2 resource-server verification; issuer decoupled (SSO = config swap); MFA/SSO deferred |
| [0013](0013-tenant-resolution-subdomain.md) | Subdomain/host-based tenant resolution | Accepted | Tenant from routed subdomain, not client body; host↔JWT cross-check; one least-privilege identity-read role; enumeration-safe login |
| [0014](0014-slot-booking-concurrency.md) | Slot-booking concurrency control | Accepted | Versioned optimistic compare-and-set (no lock, no Redis); DB rejects the second writer → 409; proven by a real concurrent test |
| [0015](0015-lead-aggregate-and-conversion.md) | Lead as a first-class aggregate, converting into the thin Patient | Accepted | Own `lead` module, one-way `lead → patient`; Patient stays clinical-minimal; exact-phone dedupe (stated v1 limit) |
| [0016](0016-encounter-to-billing-trigger.md) | Encounter → Billing trigger + auto-draft safety boundary | Accepted | Event-driven auto-**DRAFT** (issue stays manual); one-way `billing → encounter`; derived paid-state; **GST = pre-launch blocker** |
| [0017](0017-gst-tax-invoicing.md) | GST tax invoicing — build core, integrate compliance edge later | Accepted | Hybrid build; gap-free **locked-counter** numbering (deliberate break from ADR-0014); CGST/SGST intra-state; **CA sign-off mandatory** before real invoicing |
| [0018](0018-communication-sms-whatsapp.md) | Communication — SMS/WhatsApp, provider abstraction, consent & compliance | Accepted | Swappable `MessageProvider` (logging stub default, real vendor = config swap); **polling** reminders; unique-constraint idempotency (one row/one send); opt-out consent gate; window hold-vs-reject; **TRAI DLT + WhatsApp registration = pre-launch blocker** |
| [0019](0019-consent-management-dpdp.md) | Consent Management — purpose-based DPDP consent, replacing the opt-out flag | Accepted | Per-`(subject, purpose)` append-only `ConsentRecord` (marketing vs treatment); derive-latest; retires `do_not_contact` (migrated + dropped); gate is opt-out-preserving (strict opt-in deferred); **≠ ABDM Consent Manager**; **legal review required** |
| [0020](0020-pii-phi-field-encryption.md) | PII/PHI field encryption at rest (+ audit-on-read) | Accepted | App-level **AES-256-GCM** on names/phones/clinical free-text; **KMS-shaped `KeyProvider` seam** (dev default non-prod); **blind index** keeps phone dedupe; in-place backfill migration; **complementary to RLS, not redundant**; clinical-read audit; closes B3 (residual: real KMS, TDE) |
| [0021](0021-audit-event-pii-minimization.md) | Keep PII/PHI out of the audit trail and event payloads | Accepted | Closes ADR-0020's shadow-copy residual: PII **omitted** from events (they're serialized into `event_publication` too — a second sink) + consumers read the source API; diagnosis no longer embedded in the invoice line; generic audit-layer redactor future-proofs `audit_log`; proven plaintext-free in both sinks |
| [0022](0022-kms-envelope-provider.md) | Production KMS-backed KeyProvider (envelope + rotation) | Accepted | `VaultKeyProvider` — KEK stays in the KMS, app caches a KMS-wrapped **DEK** (chose DEK-cache over per-field KMS calls); keyId = DEK version; **rotation real** (old+new coexist); proven vs. **live Vault** offline; cloud KMS is a config/client swap validated at deploy; dev default unchanged |
| [0023](0023-ipd-bed-occupancy.md) | IPD bed occupancy — current-state + append-only history | Accepted | First "Hospital OS" module: continuous occupancy over time. Bed state + append-only `BedAssignment`; **double-occupancy guarded by `@Version` (like ADR-0014) + active-assignment unique index**; transfer is one atomic tx (no two-beds/zero-beds window); DISCHARGED immutable; **NURSE role added**; admission reason encrypted (ADR-0020); IPD billing = deferred seam |
| [0024](0024-ipd-billing-bed-day-charges.md) | IPD billing — bed-day charges accrued at discharge | Accepted | Consumes the ADR-0023 seam: on `PatientDischarged`, auto-drafts an inpatient **Invoice** (reuse, not fork) with per-ward-type bed-day lines from `BedAssignment` history; **TAXABLE** — first real exercise of ADR-0017's CGST/SGST; day-count = `ceil(24h)`,min 1 (flagged); `unique(admission_id)` idempotency; rates as data (tariff table); GST/day-count folded into the CA blocker |
| [0025](0025-pharmacy-inventory-dispensing.md) | Pharmacy — inventory, dispensing against a prescription, dispensed→billable | Accepted | Closes the Rx loop: single on-hand `quantity` per (medicine,facility) — **batches/expiry deferred**; overselling guarded by **atomic conditional `UPDATE … WHERE quantity>=:n` + `CHECK(quantity>=0)`** (rejected `@Version` — thrashes on a quantity), proven by a real concurrent test; dispensing **references** the free-text encounter (no Rx parsing; e-prescribing deferred); **PHARMACIST role added** + prescribe/dispense separation; billing consumes `MedicinesDispensed` + reads `PharmacyDirectory` (one-way `billing → pharmacy`, dependency-neutral `taxable` DTO), auto-drafts a **TAXABLE** invoice, `unique(dispense_id)` idempotency; medicine GST/HSN folded into the CA blocker; **drug-safety + controlled-substance = new hard pre-launch blocker** |
| [0026](0026-lab-orders-results-billing.md) | Lab — order/result lifecycle, encrypted results with audit-on-read, orders→billing | Accepted | `LabOrder` **status lifecycle** ORDERED→COLLECTED→RESULTED→REPORTED (+CANCELLED) as current-state + append-only `LabResult` history; **REPORTED immutable** (corrections are appended, never edits); versioned transitions → single-winner race (proven). Result value + interpretation **ENCRYPTED** (ADR-0020), kept out of events/audit (ADR-0021), and **read-audited** (`LAB_RESULT_VIEWED`) — the strongest use of audit-on-read yet. **LAB_TECHNICIAN role added** + order/fulfil separation (DOCTOR orders, tech fulfils). billing consumes `LabOrdered` + reads `LabDirectory` (one-way `billing → lab`), **bills at ORDER time**, **EXEMPT by default** (diagnostic-services exemption — the contrast with TAXABLE medicines), `unique(lab_order_id)` idempotency (proven). v1 stores value+unit+free-text range + **manual** abnormal flag; structured ranges deferred. Lab GST folded into A1; **critical-value alerting = new patient-safety blocker** |
| [0027](0027-frontend-spa-stack.md) | Frontend SPA stack — React + TS, OpenAPI-generated client | Accepted | Makes ADR-0009 concrete: **Vite + React + TypeScript**; **springdoc** serves the spec at `/v3/api-docs`, **openapi-typescript + openapi-fetch** generate the typed client (the contract — no hand-written DTOs); **TanStack Query** for server state (errors/loading first-class); **React Router** protected shell; **CSS-token + CSS-Modules** bespoke clinical design (IBM Plex; mono for identifiers); JWT in memory+sessionStorage with a 401→login interceptor; **guarded dev tenant header** locally (ADR-0013); **foundation + patient register→search→detail slice** only — every other module's screens + the WhatsApp bot deferred. Flags patient read-endpoint pagination + encrypted-name search as backend follow-ups |

## Notes on numbering & supersession
- **ADR-0001 (scope cut)** was elevated to the first record because it's the highest-leverage decision
  in the whole design — it defines the domain everything else serves. The technical ADRs were
  renumbered accordingly relative to the summary table that previously lived in `../README.md §16`.
- **ADR-0003 (NestJS) is superseded by ADR-0011 (Java + Spring Boot).** Per convention we did *not*
  rewrite or renumber 0003 — its content stands as the historical rationale; only its Status changed.
  The downstream re-derivations live in the affected ADRs: outbox → Spring Modulith registry (0006),
  RLS session var → Hibernate multi-tenancy (0005), FHIR → HAPI FHIR (0008), BFF → Spring edge (0009),
  LLM client → Java SDK/`RestClient` (0010).
- **Redis** was intentionally *not* given a standalone ADR: a low-stakes, reversible infra choice. After
  ADR-0011 it is **off the event path** (Spring Modulith replaces the queue); its remaining roles
  (cache, rate-limits, optional slot-hold locks via Redisson/Lettuce) are recorded in
  [ADR-0005](0005-multitenancy-rls.md) and the stack table in `../README.md`.

## Open flags requiring a human decision
- _None open._ The former §4.2 "in-proc bus vs. separate worker processes" inconsistency is **resolved**
  by ADR-0011: v1 consumers are in-process Spring Modulith listeners (durability from the registry);
  separate worker processes appear only after broker externalization (see
  [ADR-0006](0006-transactional-outbox-eventing.md)). §4.2 has been updated to match.
