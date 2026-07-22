# ADR-0026 — Lab: order/result lifecycle, encrypted results with audit-on-read, orders → billing

**Status:** Accepted · **Date:** 2026-07-22

Builds directly on the Pharmacy slice (ADR-0025) — the closest structural analogue: an order raised against
an encounter, fulfilled by a distinct licensed actor, then billed. Reuses ADR-0016 (auto-draft/gate-issue),
ADR-0017 (GST), ADR-0020 (field encryption + audit-on-read), ADR-0021 (no PII in events/audit), and
ADR-0023's status-lifecycle-with-history modelling.

## Context

Encounters can document a free-text prescription (→ Pharmacy) but there is no way to **order a diagnostic
test**, record its **result**, or **bill** for it. Lab results are also the **most sensitive clinical data in
the platform** — infectious-disease markers, oncology panels, genetic findings — so how the result value is
stored, logged, and exposed is a first-order design concern, not an afterthought.

## Decision

### 1. Order lifecycle — current-state status + append-only result history (not event-sourcing)

A `LabOrder` carries a single current `status` and moves through:

```
ORDERED ──collect──▶ COLLECTED ──result──▶ RESULTED ──report──▶ REPORTED
   │                     │
   └─────── cancel ──────┘   (CANCELLED only before results exist)
```

Same "current-state aggregate + append-only history" pattern as Billing's Payment, Consent, IPD's
`BedAssignment`, and Pharmacy's `DispenseRecord` — **deliberately not event-sourcing** (ADR-0006 stores
state-carrying aggregates). The results themselves are the append-only stream: `LabResult` rows, one per
`(order, test)`, never updated in place.

**Irreversible transitions (clinical-integrity constraint, identical to a COMPLETED encounter / DISCHARGED
admission):** `REPORTED` is **immutable** — the reported result is a signed clinical artifact. A correction is
**a new appended `LabResult`** (`is_amendment = true`), never an edit of the reported row; the original stays
for the record. `CANCELLED` is terminal and only reachable **before** results exist (`ORDERED`/`COLLECTED`).
The versioned transitions (`@Version` on `LabOrder`) make "two technicians resulting/reporting the same order"
a single-winner race — the DB rejects the second writer, exactly like ADR-0023's bed transitions.

### 2. Result data sensitivity — encrypted value + interpretation, out of events/audit, audit-on-read

Lab results are **exactly the category ADR-0020's audit-on-read was built for.** Therefore:
- **`result_value` and `interpretation` are ENCRYPTED at rest** (ADR-0020 `EncryptedStringConverter`) — the
  actual finding is ciphertext to a DBA / stolen backup / compromised app credential.
- **They never enter event payloads or audit snapshots** (ADR-0021): `LabResultsEntered` carries only
  `{orderId, testId}` ids, never the value or the abnormal flag; the billing/audit rails see ids and counts.
- **Result *reads* are audited** (`LAB_RESULT_VIEWED`, ids only, never the value) — the same clinical-read
  audit as `CLINICAL_RECORD_VIEWED`, because a lab result is precisely that kind of record.

**Field scope (explicit, like ADR-0020's):** encrypted = `result_value`, `interpretation` (the patient's
actual findings). Plaintext = `unit`, `reference_range` (properties of the *test*, not the patient), and the
coarse `abnormal_flag` enum. **Flagged residual:** `abnormal_flag` + the plaintext `test_id` reveal "an
abnormal result exists for test X" without the value — a deliberate low-granularity operational signal (a
future critical-value workflow needs to read it) kept honest here, same posture as ADR-0020 leaving
`date_of_birth` operational. Recorded as a C-bucket limitation, not silently accepted.

### 3. Reference ranges — value + unit + optional free-text range + a **manual** abnormal flag; structured logic deferred

v1 stores a `result_value` + `unit` + optional free-text `reference_range` + a **manually-set**
`abnormal_flag` (`NORMAL` / `ABNORMAL` / `CRITICAL`) + optional free-text `interpretation`. **Structured
reference-range logic is deferred** — no auto-derivation of normal/abnormal from ranges, no sex/age-specific
ranges, no delta-checks against prior results. The technician (or ordering doctor) sets the flag. **Trigger to
build structured ranges:** analyzer/LIS integration (an instrument feeds numeric results that must be
auto-flagged), or when cumulative trending/delta-checks are needed. Deferring keeps v1 honest — we are not
pretending to compute clinical normality we haven't validated.

### 4. Orders → billing — bill at **order time**, `billing → lab` one-way, EXEMPT by default

Lab tests are billable on the **existing** Invoice (reuse, not fork). Direction is **`billing → lab`**,
one-way — identical to `billing → encounter`/`→ ipd`/`→ pharmacy`, verified by `ModularityTests`. Billing
consumes a `LabOrdered` event and reads `LabDirectory.findOrder`, whose line DTO is **dependency-neutral** (a
`taxable` boolean + rate + HSN, **not** billing's `TaxCategory`) so lab never imports a billing type — no
cycle; billing owns the mapping. A **fourth invoice origin**: `encounter` XOR `admission` XOR `dispense` XOR
`lab_order`; `Invoice.draftForLabOrder`, `unique(lab_order_id)` idempotency with the
violation-propagates-out-of-the-tx discipline (ADR-0024/0025).

**Trigger timing = at ORDER placement** (not at report). Ordering is the billable commitment: the sample is
drawn and reagents consumed regardless of when the result is ready, and most Indian diagnostic labs bill at
order/collection. Billing at report would leave collected-but-unreported work unbilled and couple revenue to
turnaround time. Auto-draft on order, **gate the issue** (ADR-0016) — a cancelled order's DRAFT is handled by
the front desk (cancel/credit), not auto-reversed here (stated limitation).

### 5. GST — diagnostic services are **EXEMPT** by default (placeholder, folded into the CA blocker A1)

Under Indian GST, health-care services by a clinical establishment — **including diagnostic services** — are
exempt (Notification 12/2017-CT(R)). So `LabTest.taxable` defaults **false / 0%** — a deliberate contrast
with **medicines (TAXABLE, ADR-0025)** and **bed charges (TAXABLE, ADR-0024)**. The field is still
configurable (a send-out or non-diagnostic service may differ). This is the first module whose auto-drafted
lines are **EXEMPT by default**, exercising that path end-to-end. **Not tax advice** — exemption category /
HSN(SAC) placeholders need the same CA sign-off as every other billable line; **folded into blocker A1**, not
a parallel blocker.

### 6. Role — a **LAB_TECHNICIAN** role is added (the NURSE/PHARMACIST test again)

Applying the same test as ADR-0023 (NURSE) and ADR-0025 (PHARMACIST): is fulfilment a genuinely distinct
**licensed** access boundary, or does an existing role fit? Sample collection and result entry are a distinct
licensed laboratory function — not clinical documentation (DOCTOR), not front-desk (RECEPTIONIST), not ward
nursing (NURSE), not dispensing (PHARMACIST). So a **LAB_TECHNICIAN** role is added. This yields a real
**order/fulfil separation of duties**: the **DOCTOR orders** (clinical authority — `canOrderLab`, DOCTOR
only, like `canWriteEncounter`) but does not run the bench; the **LAB_TECHNICIAN collects/results/reports**
(`canManageLabFulfilment`, LAB_TECHNICIAN/ORGADMIN) but cannot order or write clinical records. Viewing a
result is a clinical read (`canViewLabResult`, DOCTOR/LAB_TECHNICIAN/ORGADMIN — the ordering clinician needs
it back), audited.

## Consequences

- One more billable origin on the same Invoice; the EXEMPT auto-draft path is now exercised.
- The most sensitive clinical values in the platform are encrypted, kept out of both durable event/audit
  sinks, and read-audited — the strongest application of ADR-0020/0021 so far.
- **Deferred (Step 7):** analyzer/instrument (HL7/LIS) integration, structured reference-range/delta-check
  logic, external-lab referral/send-outs, sample barcoding/tracking, panel/profile composition, cumulative
  result trending, and **critical-value alerting / result-acknowledgement workflow** (see below).

## Patient-safety — critical-value alerting is a real workflow gap (flagged, like Pharmacy's A7)

v1 can *record* an `abnormal_flag = CRITICAL`, but there is **no alerting / acknowledgement / escalation
workflow** — nothing guarantees a critically abnormal result reaches a clinician who acts on it. A critical
result that no one is alerted to is a patient-safety gap. **The system must not be relied upon as the
critical-result notification path** until a closed-loop alert-and-acknowledge workflow (with clinical-workflow
sign-off on escalation rules and timeouts) is built. Recorded as a hard pre-launch safety blocker in
`docs/PRE_LAUNCH_BLOCKERS.md`, alongside Pharmacy's drug-safety gate — both need real clinical input, not just
code.

## Revisit when

Analyzer/LIS integration lands (→ structured ranges + auto-flagging) · critical-value alerting workflow is
built + clinically signed off · external send-outs / panels are needed · billing-at-report is required for a
specific lab's commercial model.
