# Pre-Launch Blockers & Open Debt — consolidated index

**Purpose.** One canonical, actionable checklist of everything that stands between the current codebase
and a real pilot: compliance sign-offs, engineering gaps, known limitations, and deferred scope. It was
built by sweeping **every ADR (0001–0026)**, `SPINE.md`, `architecture/README.md`, and project memory.

**This is an index, not a second source of truth.** Every item points back to the ADR/section that owns
the reasoning — read that before acting. If the ADRs and this file ever disagree, the ADR wins; fix this
file. When you actually close an item (e.g. the GST CA review lands), **update the source ADR *and* this
document** so it doesn't go stale.

**The four buckets, most-gating first:**

| Bucket | Meaning | Gates a real launch? |
|--------|---------|----------------------|
| **A — Hard blocker** | Real human sign-off (CA / legal / telecom-Meta) required before a real patient / invoice / message. | **Yes — these are the gate.** |
| **B — Engineering pre-launch** | No code/infra exists yet for something needed before real deployment. Not a legal gate. | Yes, but resolvable by us. |
| **C — Known v1 limitation** | Deliberate, documented, safe to ship with — but keep visible. | No (accepted). |
| **D — Deferred scope** | Features/modules explicitly not built. The acknowledged roadmap. | No (roadmap). |

Severity is taken from the source ADR and **not softened** to shorten the list. Genuine categorization
ambiguities are flagged in **[§ Needs a call](#needs-a-call-genuine-ambiguities)** rather than guessed.

---

## A — HARD BLOCKERS (human sign-off before anything real)

These do not gate *code*; they gate *real patients, real invoices, real messages*. Code being correct
does not make any of these resolved.

> **Reviewer-prep briefs:** each A-blocker below has a self-contained, expert-facing brief for the human who
> signs it off, grouped by reviewer, under [`reviewer-prep/`](reviewer-prep/) (cover + index:
> [`reviewer-prep/README.md`](reviewer-prep/README.md)) — CA/tax (A1), DPDP counsel (A4/A5/A6), messaging ops
> (A2/A3), clinical/regulatory (A7/A8). When a blocker is resolved, update **both** the entry here/the source
> ADR **and** the matching brief so they don't drift.

### A1. GST / tax — CA sign-off before issuing any real invoice (consultation, IPD bed charges, pharmacy medicines **and** lab tests)
The GST data model, numbering, and CGST/SGST split are built and *structurally* correct, but the actual
**HSN/SAC codes, rate correctness, and exemption categorisation are placeholders** (the consultation SAC
`999311` + `EXEMPT` default are unreviewed). Formal GST rounding is not modelled either.
**Now also covers IPD bed charges (ADR-0024):** bed-day **rates, HSN/SAC (`996311`), GST rate (`12%`) and
TAXABLE category, and any room-category exemption thresholds** are unreviewed placeholders (config +
`bed_day_tariff` table); and the **bed-day-counting rule** (`ceil(24h)`, min 1, per segment) is a
**business-policy/CA confirmation** item. The **transfer-boundary rule is now explicit and isolated**: the
live default is **`TransferDayPolicy.CHARGE_BOTH`** (a same-24h-window transfer charges a full bed-day to
**both** wards) — pinned by a test, changeable in one place; the alternatives (`APPORTION`,
`ASSIGN_TO_LAST_WARD`) are named but unbuilt, awaiting the policy call.
**Now also covers pharmacy medicines (ADR-0025):** per-medicine **HSN code (`3004` placeholder), GST rate
(`12%` placeholder) and TAXABLE category** are set at catalog time and are **unreviewed placeholders** — the
`taxable`/rate/HSN snapshot flows straight onto the dispensed invoice line. Medicine tax treatment (rate
slabs, life-saving-drug exemptions) needs the same CA sign-off as consultation/bed charges.
**And lab tests (ADR-0026):** diagnostic services default to **EXEMPT** (`taxable = false`, 0%) on the
health-care-services exemption — a **placeholder categorisation**, not a reviewed legal conclusion. A test
configured taxable (e.g. a non-diagnostic or send-out service), or a CA determination that a given test is
not exempt, both need review; the `taxable`/rate/HSN snapshot flows straight onto the ordered invoice line.
- **Source:** [`ADR-0017`](architecture/adr/0017-gst-tax-invoicing.md) ("NOT tax advice"), [`ADR-0016 §GST`](architecture/adr/0016-encounter-to-billing-trigger.md), [`ADR-0024 §3/§5`](architecture/adr/0024-ipd-billing-bed-day-charges.md) (`TransferDayPolicy`), [`ADR-0025 §4`](architecture/adr/0025-pharmacy-inventory-dispensing.md) (medicine GST/HSN), [`ADR-0026 §5`](architecture/adr/0026-lab-orders-results-billing.md) (lab EXEMPT default)
- **Owner:** qualified CA / tax consultant (+ hospital finance for the day-counting/transfer-day policy)
- **Done when:** a CA has reviewed and signed off (in writing) the HSN/SAC assignments, rates, and exemption categories for consultation, bed-day charges (incl. room-category thresholds), medicines (rate slabs / exempt drugs) **and lab tests** (confirming the diagnostic-services exemption per test / send-out); placeholders replaced with reviewed values; the **transfer-day policy** confirmed (keep `CHARGE_BOTH` or set `APPORTION`/`ASSIGN_TO_LAST_WARD` in `TransferDayPolicy`); sign-off recorded.

### A2. SMS — TRAI DLT registration before any SMS is delivered
Every SMS **sender/header and every content template** must be registered on TRAI DLT. The template
strings in code are **illustrative** and must be reconciled to the approved DLT template text.
- **Source:** [`ADR-0018 §2`](architecture/adr/0018-communication-sms-whatsapp.md), [`README §8.4`](architecture/README.md), [`README §19.2`](architecture/README.md)
- **Owner:** telecom/DLT operational task (business + ops)
- **Done when:** principal entity + header + each template are DLT-registered and approved; code template strings match the approved text; a real SMS provider is wired (see B7).

### A3. WhatsApp — Meta Business template approval before any WhatsApp message
Business-initiated WhatsApp messages require **Meta-approved templates** (via a BSP), plus session-vs-
template-message rules.
- **Source:** [`ADR-0018 §2`](architecture/adr/0018-communication-sms-whatsapp.md), [`README §8.4`](architecture/README.md)
- **Owner:** Meta/BSP-facing operational task
- **Done when:** WhatsApp Business + BSP set up; each business-initiated template submitted and Meta-approved; provider wired (see B7).

### A4. DPDP — legal-counsel review of the consent program
Purpose-based consent tracking is technically possible but is **not, by itself, a complete DPDP
compliance program.**
- **Source:** [`ADR-0019 §Legal-review flag`](architecture/adr/0019-consent-management-dpdp.md), [`README §8.2`](architecture/README.md), [`README §14 (Breach)`](architecture/README.md)
- **Owner:** DPDP / legal counsel
- **Done when:** legal-reviewed **notice text** is in place (and its `noticeVersion` tag recorded), a **grievance officer** is designated, a **breach-notification runbook** is signed off, a **data-principal-rights** (access/correction/erasure) process is defined, and any required **registration** is confirmed — all documented.

### A5. DPDP — explicit legal sign-off on the *opt-out-preserving consent migration reasoning*
Distinct from A4's general review, and called out on purpose. The v1 gate treats **absence of a consent
record as permission to send** (not strict opt-in), and the `do_not_contact → WITHDRAWN(MARKETING)`
migration means subjects who were **fully blocked** will **again receive treatment reminders**. That
specific reasoning needs explicit legal sign-off, not just a general nod.
- **Source:** [`ADR-0019 §"opt-out-preserving"` and §"Behaviour change, stated"](architecture/adr/0019-consent-management-dpdp.md)
- **Owner:** DPDP / legal counsel
- **Done when:** counsel has signed off (in writing) on **(i)** treating absence-of-record as permission for v1, and **(ii)** resuming treatment reminders for `do_not_contact`-migrated subjects — **or** directed a change (e.g. strict opt-in / a re-consent sweep) if not acceptable.

### A6. AI — signed data-processing agreement before any PHI reaches a model provider  *(conditional / dormant)*
The AI tier is **not built** (bucket D), so this does not gate *today's* launch — but it is a hard legal
gate the moment AI-on-PHI is switched on: no PHI may leave to a model provider without a signed DPA.
- **Source:** [`ADR-0010`](architecture/adr/0010-ai-event-consumer.md), [`README §15`](architecture/README.md)
- **Owner:** legal (DPA)
- **Done when:** a DPA is signed **before** the first PHI-bearing prompt is sent. Until AI ships, this stays dormant. *(Placement flagged in [§ Needs a call](#needs-a-call-genuine-ambiguities).)*

### A7. Pharmacy — drug-safety checking + controlled-substance register before real dispensing
The pharmacy dispensing loop is built (stock, dispense-against-Rx, taxable billing), but two capabilities that
are **clinical-safety / regulatory obligations, not features**, are **not built** — and dispensing real drugs
without them is unsafe and, for scheduled drugs, unlawful:
- **Drug-interaction & allergy checking** — the system does **not** parse the prescription or check
  interactions/allergies/duplicate-therapy/dose. A pharmacist dispensing here has no software safety net.
- **Controlled-substance (NDPS "scheduled drug") register & handling** — no schedule classification, no
  statutory register, no dispense-limit / prescriber-validation controls required for scheduled medicines.
Like GST (A1) and DPDP (A4), these need **real domain + regulatory input** (clinical pharmacology + a
pharmacy-licensing/NDPS view), not just engineering. **Until they land, v1 is explicitly not safe for real
dispensing** (batches/expiry, C12, compound the same conclusion). This is a hard gate the moment a real drug
leaves a real shelf against a real patient.
- **Source:** [`ADR-0025 §"Patient-safety/regulatory"`](architecture/adr/0025-pharmacy-inventory-dispensing.md), `SPINE.md` (Pharmacy)
- **Owner:** clinical pharmacologist + pharmacy-licensing/NDPS counsel (+ eng to build once the rules are defined)
- **Done when:** an interaction/allergy check gates dispensing (with a signed-off drug database), and a
  controlled-substance register + scheduling controls are built and reviewed against NDPS/state pharmacy rules —
  or dispensing of real/scheduled drugs stays disabled until then. Recorded in writing.

### A8. Lab — critical-value alerting / result-acknowledgement workflow before relying on the system for results
The lab loop records results (encrypted, audited) and can flag a result `CRITICAL`, but there is **no
alerting / acknowledgement / escalation workflow** — nothing guarantees a critically abnormal result reaches a
clinician who acts on it, and nothing records that they did. A critical result that no one is alerted to is a
**patient-safety gap** (the lab analogue of Pharmacy's A7). Like drug-safety, this needs **clinical-workflow
input** (escalation rules, timeouts, closed-loop acknowledgement), not just code.
- **Source:** [`ADR-0026 §"Patient-safety"`](architecture/adr/0026-lab-orders-results-billing.md), `SPINE.md` (Lab)
- **Owner:** clinical lead / lab director (workflow + escalation rules) + eng to build once defined
- **Done when:** a closed-loop critical-value alert-and-acknowledge workflow is built and clinically signed off
  (who is alerted, how, within what time, and how acknowledgement is recorded) — until then the system must
  **not** be relied on as the critical-result notification path (state it to pilot users). Recorded in writing.

---

## B — ENGINEERING PRE-LAUNCH (ours to build; no legal gate)

Needed before real deployment, but resolvable by engineering without an external sign-off.

- [ ] **B1. Production auth keys + secret management.** The slice generates an **ephemeral RSA keypair at
  startup** — every restart invalidates all tokens. Production must load JWT signing keys from a secret
  manager with **rotation + a JWKS endpoint**; and no secret manager holds the other secrets (DB creds,
  provider keys) yet.
  *Source:* [`ADR-0012 §Consequences`](architecture/adr/0012-authentication-jwt.md), [`README §14 (Secrets/AuthN)`](architecture/README.md) · *Done when:* keys load from a secret manager (not boot-generated), rotate, and are served via JWKS; tokens survive restarts; all secrets live in the manager.

- [ ] **B2. Edge: wildcard DNS + TLS + ingress host-routing.** Wildcard DNS (`*.clinova.in`),
  wildcard/per-tenant **TLS** (+ HSTS), ingress that routes **only provisioned subdomains**, and
  `X-Forwarded-Host` trust from the trusted proxy only. **None built — and the tenant-isolation trust
  model rests on this edge config** (ADR-0013's whole "host is trustworthy" argument).
  *Source:* [`ADR-0013 §Deployment note`](architecture/adr/0013-tenant-resolution-subdomain.md) ("before first real customer onboarding"), [`README §14 (Transport)`](architecture/README.md) · *Done when:* wildcard DNS + TLS provisioned; ingress admits only provisioned subdomains and forwards `X-Forwarded-Host` from the trusted proxy only; a bogus `Host` provably can't reach the app.

- [x] **B3. PII/PHI technical safeguards — mostly RESOLVED ([`ADR-0020`](architecture/adr/0020-pii-phi-field-encryption.md)).** Application-level **AES-256-GCM
  field encryption** now protects the in-scope PII/PHI at rest (patient name/phone, lead contact
  name/phone/email, **encounter clinical notes/diagnosis/prescription**, invoice recipient name), behind a
  KMS-shaped `KeyProvider` seam; phone dedupe preserved via a blind index; existing rows migrated
  in place (V12/V13). **Audit-on-read** added for the Encounter clinical-record view
  (`CLINICAL_RECORD_VIEWED`). **Audit/event-payload plaintext shadow copy CLOSED ([`ADR-0021`](architecture/adr/0021-audit-event-pii-minimization.md)):** PII/PHI
  removed from event payloads and audit snapshots — proven plaintext-free in **both** durable sinks
  (`audit_log.new_state` *and* `event_publication.serialized_event`) by raw-SQL test; the diagnosis is no
  longer embedded in the invoice line description either; a generic audit-layer redactor future-proofs
  `audit_log`. Proven by raw-SQL-at-rest, migration, dedupe, read-audit, and audit/event no-PII tests.
  **KMS-backed provider MECHANISM built + proven ([`ADR-0022`](architecture/adr/0022-kms-envelope-provider.md)):** a `VaultKeyProvider` does real envelope
  encryption (KEK stays in the KMS, non-exportable; app holds only a cached, KMS-wrapped DEK) behind the
  same `KeyProvider` seam — selected by `clinova.crypto.provider=vault`, dev/CI still default to LocalDev.
  **Key rotation is real** (new DEK version; old + new keyId coexist, proven across a simulated restart).
  Proven against a **live local Vault** container (offline).
  **Residual (still open — do not close B3 entirely):**
  (i) the **specific cloud-provider binding** (AWS/GCP KMS) — same interface, one client class — must be
  **validated in a real cloud environment at deploy time** (no egress here to prove it);
  (ii) **automated rotation scheduling** + an explicit **bulk re-encryption** sweep (the *mechanism* is
  built; automation is not);
  (iii) **TDE / disk + object-store encryption** as the infra baseline (deployment checklist);
  (iv) **`event_publication` future-proofing** relies on the "events carry no PII" convention + a test, not
  an enforced serialization guard (ADR-0021); **staff-identity PII** (`UserCreated.email`) out of scope;
  (v) `date_of_birth` (quasi-identifier) left operational by deliberate call.
  *Source:* [`ADR-0020`](architecture/adr/0020-pii-phi-field-encryption.md), [`ADR-0021`](architecture/adr/0021-audit-event-pii-minimization.md), [`ADR-0022`](architecture/adr/0022-kms-envelope-provider.md), [`README §14`](architecture/README.md) · *Done when (residual):* cloud KMS client wired + validated in a real cloud env; automated rotation + bulk re-encrypt; TDE enabled at the infra layer. (Real KMS binding + rotation mechanism + audit-shadow-copy — **done**.) Field/algorithm/key adequacy is assessed by the **A4** DPDP legal review.

- [ ] **B4. Backups / DR.** No **PITR**, no documented **RPO/RTO**, no **restore drill**. Table stakes
  before real patient data lands.
  *Source:* [`README §17`](architecture/README.md), [`ADR-0004`](architecture/adr/0004-postgresql-datastore.md) · *Done when:* PITR configured, RPO/RTO documented, ≥1 successful restore drill completed.

- [ ] **B5. Observability + event-delivery failure handling.** No structured logs w/ `correlationId`,
  metrics, traces, or per-tenant SLOs. And async listener failures leave **incomplete event
  publications** that need a configured **retry + dead-letter/alerting** strategy, plus periodic
  **purging** of completed `event_publication` rows.
  *Source:* [`README §17`](architecture/README.md), [`ADR-0006 §Consequences`](architecture/adr/0006-transactional-outbox-eventing.md) · *Done when:* logging/metrics/tracing wired; alerting on error rates + SLO breaches; DLQ/alert for never-completing publications; completed-publication cleanup scheduled.

- [ ] **B6. The frontend exists in FOUNDATION form only ([`ADR-0027`](architecture/adr/0027-frontend-spa-stack.md)).** The cross-cutting spine is
  built and proven end-to-end: a **React + TypeScript + Vite SPA** consuming the Spring edge through an
  **OpenAPI-generated typed client** (`springdoc` now serves `/v3/api-docs`; `openapi-typescript` +
  `openapi-fetch`), **real JWT login** (ADR-0012) with a protected-route shell and 401→login handling,
  **subdomain tenant context** (ADR-0013, guarded dev header locally), **TanStack Query** data layer, a
  design-token system, and **two vertical slices — patients** (register → search → detail) **and
  scheduling** (provider availability day view → book an appointment → patient-detail wiring, with the
  **409 double-booking conflict** handled as a recoverable UI state, ADR-0014) — both with first-class
  400/401/403/409 states and role-aware controls. **Still open (the large remainder):** every other
  module's screens (billing, encounter, pharmacy, lab, IPD, leads, consent, reports/owner dashboard),
  scheduling's own cancel/reschedule/recurring-availability/waitlist + multi-day calendar UI, and the
  **WhatsApp bot client** (a first-class v1 peer client — *not started*). Auth
  hardening for the client (refresh/httpOnly-cookie session) tracks with **B1**. *(Straddles B/D; see
  [§ Needs a call](#needs-a-call-genuine-ambiguities).)*
  *Source:* [`ADR-0009`](architecture/adr/0009-react-spa-bff.md), [`ADR-0027`](architecture/adr/0027-frontend-spa-stack.md), [`README §8.4 / §9`](architecture/README.md) · *Done when:* the internal SPA covers the revenue-loop flows for every live module and the WhatsApp bot handles booking/reminders.

- [ ] **B10. Read APIs for the UI — pagination, searchable read model, per-facility filtering (surfaced by ADR-0027 Step 9, both slices).**
  Read endpoints were added to serve each UI slice; they work but are minimal:
  - **Patients:** `GET /api/patients` (+ `/{id}`) — the list is **capped at 200 and unpaginated**, and
    because patient **names are encrypted at rest** (ADR-0020) they **cannot be SQL-searched** →
    server-side search is **exact-phone only** (blind index); name search is a client-side filter over the
    returned page. Needs pagination + a **CQRS read model** (ADR-0007) or searchable encryption.
  - **Scheduling:** `GET /api/scheduling/providers`, `/api/scheduling/slots`, `/api/appointments?patientId=`
    (added because the controllers were write-only). Slot windows are **unpaginated** (bounded by day — fine
    for v1; a month/agenda view needs paging) and **role-gated but not facility-filtered** (RLS scopes to
    tenant). Booked-slot patient names are resolved **client-side (N+1 `usePatient`)** — a batch lookup or a
    server join is an optimization. Availability **creation** (opening slots) is **API-only** — no UI.
  - Also **no `/me` profile endpoint** (the JWT carries roles + ids but no display name), so the UI shows
    role + short id; and **`/v3/api-docs` + Swagger UI are public in dev** and must be disabled/secured in
    production.
  *Source:* [`ADR-0027`](architecture/adr/0027-frontend-spa-stack.md), [`ADR-0007`](architecture/adr/0007-cqrs-read-models.md), [`ADR-0020`](architecture/adr/0020-pii-phi-field-encryption.md), [`ADR-0014`](architecture/adr/0014-slot-booking-concurrency.md) · *Done when:* list/slot reads are paginated + facility-filterable, name/demographic search is served by a read model, a `/me` endpoint exists, and the OpenAPI docs are gated in production.

- [ ] **B7. Real message provider wired.** Only `LoggingMessageProvider` (zero external calls) exists; the
  real MSG91/Gupshup provider (config-gated, env creds) is not implemented. (Also blocked by A2/A3, but
  the integration itself is engineering.)
  *Source:* [`ADR-0018 §1`](architecture/adr/0018-communication-sms-whatsapp.md), `SPINE.md` (Communication) · *Done when:* a real provider is wired behind config with env credentials and a real send succeeds end-to-end (post-DLT).

- [ ] **B8. Onboarding data importer.** Clinics arrive with Excel/legacy data; no importer exists.
  *(Straddles B/D — see [§ Needs a call](#needs-a-call-genuine-ambiguities).)*
  *Source:* [`README §19.5`](architecture/README.md) · *Done when:* an importer ingests a clinic's existing patient/appointment data with validation + tenant scoping.

- [ ] **B9. Supply-chain security.** Dependency scanning, SBOM, and signed builds are not set up.
  *Source:* [`README §14 (Supply chain)`](architecture/README.md) · *Done when:* dependency scanning in CI, SBOM generated, builds signed.

---

## C — KNOWN V1 LIMITATIONS (documented; safe to ship, keep visible)

Deliberate calls. Fine to pilot with — but a pilot operator should know them.

- **C1. Exact-phone dedupe only.** Lead→Patient conversion matches on exact phone; different-phone
  duplicates won't merge, a shared family phone can mis-link two people. No fuzzy/MDM. — [`ADR-0015`](architecture/adr/0015-lead-aggregate-and-conversion.md)
- **C2. Overpayment unguarded by design.** Payments are append-only rows with derived paid-state; nothing
  caps a recorded payment at the invoice balance. — [`ADR-0016`](architecture/adr/0016-encounter-to-billing-trigger.md)
- **C3. GST edge gaps.** Recipient **address absent** (Patient is thin) → fine for small-value **B2C** but
  **B2B / > ₹50,000** invoices legally need it; GST **rounding** is plain integer-paise halving, not the
  formal rule; **no PDF/print template** (data-only). — [`ADR-0017`](architecture/adr/0017-gst-tax-invoicing.md)
- **C4. Consent is opt-out-preserving, not strict opt-in.** Absence of a record permits sending;
  withdrawal is **staff-mediated** (no self-service); `noticeVersion` is a tag, not managed content;
  consent is not expiry/renewal-aware. *(The reasoning itself needs the A5 sign-off.)* — [`ADR-0019`](architecture/adr/0019-consent-management-dpdp.md)
- **C5. Messaging operational limits.** Single-instance poller; polling granularity = poll interval (no
  sub-minute precision); stuck-`QUEUED` messages aren't retried; reminder template strings are
  illustrative until reconciled with DLT (→ A2). — [`ADR-0018`](architecture/adr/0018-communication-sms-whatsapp.md)
- **C6. Booking loser gets 409, no auto-retry / no waitlist.** Under same-slot contention, losers must
  re-fetch and re-pick. — [`ADR-0014`](architecture/adr/0014-slot-booking-concurrency.md)
- **C7. No Facility/Department aggregates; Patient trimmed.** Facility/Department are scoping columns, not
  entities; Patient has no ABHA/family/timeline and MRN is a demo generator, not a real strategy. — [`ADR-0001`](architecture/adr/0001-v1-scope-revenue-loop.md), `SPINE.md`
- **C8. Single-primary scaling ceiling / noisy neighbor.** One Postgres primary; a large tenant's load can
  affect others on shared tables until the staged-isolation path (schema-per-tenant, unbuilt) is used. — [`ADR-0004`](architecture/adr/0004-postgresql-datastore.md), [`ADR-0005`](architecture/adr/0005-multitenancy-rls.md)
- **C9. Cross-context eventual consistency.** Invoice drafts, dashboards, and reminders lag the committing
  transaction; UIs must show "as of" and never assume a synchronous cross-context read. — [`ADR-0006`](architecture/adr/0006-transactional-outbox-eventing.md), [`ADR-0007`](architecture/adr/0007-cqrs-read-models.md)
- **C10. Modulith event-registry DDL is version-coupled.** `event_publication` DDL is hand-mirrored in the
  V1 migration and tied to the Spring Modulith version — re-sync on upgrade. — `SPINE.md` (Findings)
- **C11. `tenant_directory` is not RLS-protected.** The slug→tenant_id mapping is cross-tenant reference
  data read by a dedicated two-column least-privilege role — deliberately outside RLS, proven-safe,
  flagged honestly. — [`ADR-0013`](architecture/adr/0013-tenant-resolution-subdomain.md)
- **C12. Pharmacy stock is a single on-hand quantity — no batches/expiry/FEFO.** Stock is one integer per
  `(medicine, facility)`; there is no batch/lot tracking, expiry-date-aware picking, or recall capability, and
  stock-in is a bare quantity add (no supplier/PO). Overselling is impossible (proven), but expiry safety and
  recall are not modelled. *(This limitation is part of why real dispensing is gated by A7.)* — [`ADR-0025 §1`](architecture/adr/0025-pharmacy-inventory-dispensing.md)
- **C13. Lab result value/interpretation are encrypted, but the abnormal flag is plaintext.** `result_value`
  and `interpretation` are encrypted at rest and kept out of events/audit; the coarse `abnormal_flag`
  (NORMAL/ABNORMAL/CRITICAL) is deliberately plaintext — a low-granularity operational signal a future
  critical-value workflow needs. Combined with the plaintext `test_id` it reveals "an abnormal result exists
  for test X" (not the value) to a raw-DB reader — a deliberate, flagged scoping call, same posture as C-bucket
  `date_of_birth`. Revisit if the flag itself is deemed too revealing. — [`ADR-0026 §2`](architecture/adr/0026-lab-orders-results-billing.md)

---

## D — DEFERRED SCOPE (the acknowledged roadmap; not blockers)

Explicitly not built, by design. Listed compactly so it stays visible without pretending to be a gate.

- **Whole contexts (ADR-0001):** deep EMR · Radiology/RIS · OT · Insurance/Claims/TPA/PMJAY · HR/Payroll.
  *(IPD/Beds built — ADR-0023/0024; Pharmacy dispensing loop built — ADR-0025; Lab ordering→results→billing
  built — ADR-0026; each with the sub-features below deferred.)*
- **Pharmacy (ADR-0025):** supplier/purchase-order/procurement, batches/expiry/FEFO, structured
  e-prescribing (the Rx stays free-text), drug-interaction/allergy checking + controlled-substance register
  (→ **A7**, hard blocker), batch recall, stock-take/adjustment, reorder alerts, returns/wastage, medicine
  GST/HSN reviewed values (→ **A1**).
- **Lab (ADR-0026):** analyzer/instrument (HL7/LIS) integration, structured reference-range/delta-check logic
  (v1 flags are manual), external-lab referral/send-outs, sample barcoding/tracking, panel/profile
  composition, cumulative result trending, critical-value alerting workflow (→ **A8**, patient-safety
  blocker), lab-test GST reviewed values (→ **A1**).
- **Analytics / owner dashboard (ADR-0007):** CQRS read models + projectors — *a headline value prop, not
  yet built.*
- **AI copilot tier (ADR-0010):** note summarization, ICD/SNOMED coding assist, no-show scoring, lead
  scoring, NL analytics — all deferred (and gated by A6 when built).
- **ABDM / interop (ADR-0008, 0019):** ABHA linking, HIP/HIU data exchange, HAPI-FHIR translation layer,
  and **ABDM Consent Manager** (health-record-sharing consent — *separate from the DPDP comms consent in
  ADR-0019; do not conflate*).
- **Scheduling (ADR-0014):** cancellation, rescheduling, recurring availability rules, waitlisting,
  appointment-type/duration variance, no-show prediction, self-service booking.
- **Lead / Growth (ADR-0015):** fuzzy matching / MDM, lead scoring, campaigns/marketing automation, family
  linking, self-service capture.
- **Patient CRM depth (ADR-0001/0015):** family links, medical timeline, ABHA, real MRN strategy, address.
- **Encounter (ADR-0016):** amendments/addenda to completed (immutable) records.
- **Billing & payments (ADR-0017, README §8.3):** e-invoicing/IRN + dynamic QR (turnover-gated),
  credit/debit notes, reverse charge, TDS/TCS, GSTR return-filing, IGST/inter-state, shared-GSTIN
  grouping, PDF/print template, estimates/packages, refunds, insurance/claims, and the **payment gateway**
  (UPI/card via Razorpay/Cashfree) + reconciliation webhooks.
- **Communication (ADR-0018):** delivery-status webhooks, inbound/two-way messaging, campaigns/broadcast,
  template-authoring UI, email channel, multi-instance poller coordination, DLT-registration workflow
  tooling.
- **Consent (ADR-0019):** self-service patient portal, data-principal-rights handling, grievance-redressal
  workflow, notice-content versioning/management UI, multi-language notices, consent expiry/renewal, strict
  opt-in.
- **Auth (ADR-0012):** MFA, enterprise SSO/federation, refresh tokens, logout/revocation, password reset,
  self-registration.
- **Platform (ADR-0002/0005/0006):** broker externalization (Kafka/RabbitMQ), staged tenant isolation
  (schema-/DB-per-tenant), context extraction to services.

---

## Needs a call (genuine ambiguities)

Flagged rather than force-decided (Step 7):

1. **Pricing model — business/GTM, not eng/legal.** Per-seat vs per-location vs %-of-collections; "decide
   before GTM." Doesn't fit A–D (it's a business decision). — [`README §19.6`](architecture/README.md)
2. **Frontend + WhatsApp bot (B6) and data importer (B8): B or D?** Placed in **B** because a real launch
   is impossible without them, but they are large build efforts more like roadmap than "hardening." If you
   read the pilot as "internal/design-partner with us driving the API," they slide toward D. Someone owning
   the pilot definition should make this call.
3. **AI-provider DPA (A6): A or D?** It's a genuine hard legal gate (bucket A) but only for the deferred AI
   tier (bucket D). Left in **A, marked dormant**, so it isn't lost when AI is picked up.
