# ADR-0023 — IPD bed occupancy: current-state + append-only history, versioned transitions

**Status:** Accepted
**Date:** 2026-07-21
**Related:** [0014](0014-slot-booking-concurrency.md) (the concurrency analogue — versioned compare-and-set), [0016](0016-encounter-to-billing-trigger.md) (immutable-once-final clinical record; the deferred billing seam), [0015](0015-lead-aggregate-and-conversion.md) (the "add a role or reuse?" precedent), [0020](0020-pii-phi-field-encryption.md)/[0021](0021-audit-event-pii-minimization.md) (the admission reason is encrypted clinical free-text, kept out of events), [0006](0006-transactional-outbox-eventing.md) (state-stored aggregates, not event sourcing).

## Context

Every prior module records **discrete events** (a booking, a payment, a consent). IPD is the first that
models **continuous occupancy over time**: a patient occupies a bed from admission to discharge, a bed
cannot be double-occupied, and patients transfer between beds mid-stay. This is what turns Clinova from a
CRM into a Hospital OS — and it introduces a temporal-integrity problem the CRM modules never had.

Two questions decide the shape: **how to model occupancy over time**, and **how to prevent a bed being
occupied twice** — which is [ADR-0014](0014-slot-booking-concurrency.md)'s "no double-booked slot" problem
in a new shape.

## Decision

### 1. Occupancy model — (a) current-state Bed + append-only `BedAssignment` history
A **`Bed`** carries a current-occupancy **state** (`VACANT`/`OCCUPIED`); occupancy history is an
**append-only `BedAssignment`** stream (admission, bed, `from_ts`, `to_ts`). The *current* assignment is
the one with `to_ts IS NULL`; a transfer **closes** the current assignment (`to_ts` set) and **opens** a
new one. The `Admission` holds a denormalized `current_bed_id` pointer, kept in sync within the same
transaction.

**Rejected: (b) pure event-sourced occupancy** (reconstruct state by replaying assignment events). It's a
legitimate fit for occupancy, but it introduces a paradigm this project has **deliberately never used** —
[ADR-0006](0006-transactional-outbox-eventing.md) chose **state-stored aggregates that *emit* events**, not
event sourcing. Every stateful module (the versioned `AppointmentSlot`, `Invoice` + append-only `Payment`,
`ConsentRecord` history) is "current state + append-only history." IPD matches that exactly: the Bed's
state is the current occupancy (fast to read, "list vacant beds" is a simple query), `BedAssignment` is the
audit of who-was-where-when. Introducing event sourcing here for one module would fragment the persistence
model and impose projection/replay complexity we don't need. This is the reasoning, not a default.

### 2. "Double-booking a bed" and how it's prevented — versioned transition (like the slot) + a DB backstop
Double-booking here = **two admissions/transfers occupying the same bed** — the same race as two staff
booking one slot. Same rigor, same mechanism:

- **Primary: optimistic `@Version` compare-and-set on `Bed`** (`VACANT ↔ OCCUPIED`), exactly as
  [ADR-0014](0014-slot-booking-concurrency.md) guards the slot. A bed is a stateful aggregate whose state
  transition *is* the operation; the versioned `UPDATE … WHERE id=? AND version=?` matches **0 rows** for
  the loser → `OptimisticLockingFailureException` → a clean **409**. No pessimistic lock, no Redis — the
  database rejects the second writer. (`Admission` also carries `@Version` for its `ADMITTED→DISCHARGED`
  lifecycle, so concurrent transfer/discharge of the same admission has one winner too.)
- **Backstop: a partial-unique index** `bed_assignment(tenant_id, bed_id) WHERE to_ts IS NULL` — **at most
  one *open* assignment per bed**, making double-occupancy structurally impossible even if the denormalized
  `bed.state` logic were ever wrong. This mirrors ADR-0014 keeping a `UNIQUE` on slot *creation* alongside
  the versioned *transition* guard. Having both is deliberate defense-in-depth; both surface as a 409.

Why `@Version` as primary rather than the unique index alone: consistency with the proven ADR-0014 pattern,
and the bed genuinely *is* a stateful aggregate (its state drives reads and the transfer's source-vacate).
The unique index alone would guard the assignment insert but wouldn't model the bed's lifecycle.

### 3. Admission — a ward operation that *references* a clinical decision
`admit(patient, bed, admittingDoctor, reason)`: validate the bed is `VACANT` (in the target facility),
flip it `OCCUPIED` (versioned), create the `Admission` (`ADMITTED`) and its first open `BedAssignment` — one
transaction. Patient and admitting-doctor are **references resolved via existing public directories**
(`PatientDirectory`, a new minimal `UserDirectory` on iam — no parallel patient/provider concept). The
**admission reason is clinical free-text → encrypted at rest per [ADR-0020](0020-pii-phi-field-encryption.md)
and kept out of event payloads per [ADR-0021](0021-audit-event-pii-minimization.md)**.

**Role — a NURSE role is added (a real missing boundary, contrasted with the deferred GROWTH role).**
Inpatient bed management is genuinely distinct ward/nursing floor work — not OPD front-desk (`RECEPTIONIST`)
and not clinical documentation (`DOCTOR`). Unlike ADR-0015's GROWTH role (which would have *duplicated*
RECEPTIONIST's front-desk permissions, so it was deferred), a ward actor has a **distinct scope** that
should not require clinical or front-desk credentials. So: **admit/transfer/discharge = `NURSE` or
`ORGADMIN`** (`canManageAdmission`); **ward/bed setup = `ORGADMIN`** (facility infrastructure, like facility
registration). The admission still *records* an admitting **doctor** (clinical responsibility) as a
reference — separating "who processed the admission" (ward staff) from "under whose care" (the doctor).

### 4. Transfer — the temporal-integrity core, one atomic transaction
`transfer(admission, targetBed)`: in **one transaction** — close the current assignment (`to_ts`), open a
new one on the target, flip **source `OCCUPIED→VACANT`** and **target `VACANT→OCCUPIED`** (both versioned),
and repoint `admission.current_bed_id`. Because it is a single atomic transaction, **no committed state
ever shows the patient in two beds or zero beds**: MVCC readers see either the pre-transfer snapshot
(patient in source) or the post-commit snapshot (patient in target), never a partial one. A concurrent
transfer targeting the same bed loses the target's `@Version` (and the open-assignment unique index); its
**entire** transaction rolls back — including its own source-vacate — so its patient stays put and no bed is
double-claimed. Proven by a real concurrent test.

### 5. Discharge — immutable once discharged (like a COMPLETED encounter)
`discharge(admission)`: `Admission → DISCHARGED`, bed `→ VACANT`, current assignment closed —
one transaction. **A DISCHARGED admission is immutable** (no transfer/re-discharge/re-open), the same
clinical-record-integrity constraint as a `COMPLETED` Encounter ([ADR-0016](0016-encounter-to-billing-trigger.md));
a **readmission is a new `Admission`**, not a reopened one.

### 6. Billing seam — deferred (a reserved seam, not built)
An inpatient stay generates charges (bed-day rates, ICU differentials, package rates) that flow into
Billing. That is a **whole billing extension**, not this slice — recorded as a **deliberate reserved seam**
(like ADR-0001's named-but-unbuilt contexts): this slice proves **occupancy management**, not IPD billing.
`BedAssignment`'s `from_ts`/`to_ts` already provide the length-of-stay basis a future bed-day charge would
consume, so the seam is designed-for.

## Consequences
- **Positive:** occupancy modelled on the project's established state+history pattern; double-occupancy is
  a database property (versioned transition + unique-active-assignment), proven under real concurrency;
  transfer is atomic with no two-beds/zero-beds window; the admission reason is encrypted and kept out of
  the audit trail; a genuine ward-operations role boundary.
- **Negative / accepted:** the denormalized `bed.state` and `admission.current_bed_id` must be kept in sync
  within each transaction (they are; the unique index is the backstop); Ward/Bed are physical infrastructure
  with no per-type billing logic yet (`WardType` is a plain enum).
- **Deferred (see `SPINE.md`):** IPD billing (bed-day/package charges), nursing notes/vitals during stay,
  ICU workflows, OT scheduling, bed-availability/occupancy dashboards, estimated-vs-actual length-of-stay,
  ward-transfer approval workflows.

## Revisit when
IPD billing is scheduled (consume `BedAssignment` for bed-day charges) · nursing/observation charting during
a stay is needed (a stay-scoped clinical record, distinct from the OPD Encounter) · bed-availability
analytics warrant a CQRS read model (ADR-0007) · ward-transfer approvals need a workflow state machine.
