# ADR-0025 — Pharmacy: stock as on-hand quantity, conditional-decrement dispensing, dispensed → billing

**Status:** Accepted
**Date:** 2026-07-22
**Related:** [0016](0016-encounter-to-billing-trigger.md) (prescriptions originate free-text on the Encounter; auto-draft/gate-issue), [0014](0014-slot-booking-concurrency.md) (the concurrency race, in a new *quantity* shape), [0017](0017-gst-tax-invoicing.md) (medicines are TAXABLE; CA placeholder posture), [0024](0024-ipd-billing-bed-day-charges.md) (the taxable path + `billing → source` integration, reused), [0023](0023-ipd-bed-occupancy.md) (the "add a role?" test — NURSE), [0020](0020-pii-phi-field-encryption.md)/[0021](0021-audit-event-pii-minimization.md) (encryption/event-PII rules).

## Context

Prescriptions have been dead-ends since Encounter (ADR-0016): free-text, leading nowhere. Pharmacy closes
that loop — medicine stock, dispensing against a prescription, and dispensed items becoming billable — and
introduces the platform's **first true inventory problem**: finite stock that multiple dispensers draw down
concurrently. That is ADR-0014's race again, but on a **quantity**, not a binary state.

## Decision

### 1. Inventory depth — a single on-hand **quantity** per `(medicine, facility)`; batches/expiry deferred
`Stock` is one `quantity` per medicine per facility. **Rejected for v1: batch + expiry (FEFO)** modelling.
Batches are closer to real pharmacy and **expiry matters for patient safety**, but they are meaningfully
more model (batch rows, expiry, first-expiry-first-out decrement across batches, batch-aware receipts) than
the loop this slice proves (stock → dispense → bill, and the overselling race). **Explicit trigger to build
batches:** when **expiry tracking / FEFO dispensing / batch recall** is required — which it is before real
pharmacy operation (you must not dispense expired stock) — model `StockBatch(expiry)` and decrement
oldest-expiry-first; today's single `quantity` becomes the sum across a medicine's batches. **Flagged:** the
absence of expiry tracking means v1 is not safe for real dispensing on its own (see the drug-safety blocker).

### 2. Overselling — an **atomic conditional decrement** + a **`CHECK(quantity >= 0)`** backstop
Two pharmacists dispensing the last units at once must not drive stock negative.

- **Primary (b): a conditional `UPDATE`** — `UPDATE stock SET quantity = quantity − :n WHERE medicine = :m
  AND facility = :f AND quantity >= :n`, checked by **rows-affected**. One statement, atomic; if it affects
  **0 rows** the stock was insufficient (or gone concurrently) → a clean **409**, and **no read-modify-write
  window** to race. Stock-in is the mirror: an `INSERT … ON CONFLICT … DO UPDATE SET quantity = quantity + :n`.
- **Backstop (c): `CHECK (quantity >= 0)`** — negative stock is **structurally impossible** regardless of
  any code path. (Same defense-in-depth as ADR-0023's active-assignment unique index alongside `@Version`.)
- **Rejected (a): optimistic `@Version` compare-and-set.** It's the right tool for a *state flip* (a slot,
  a bed). For a **quantity**, a version-retry loop would **thrash** under contention — every concurrent
  dispenser reloads, recomputes, and re-collides as the version keeps moving. The conditional decrement is a
  single atomic statement that needs no retry loop: the DB does the compare-and-subtract in one shot. This
  is the same "the database rejects the second writer" principle as ADR-0014, chosen in the shape that fits
  a counter rather than a flag.

### 3. Dispensing — linked to a **prescription reference**, not parsed from free-text
The prescription is **free-text on a completed Encounter** (ADR-0016); the system **cannot reliably parse
it into structured drug lines**. So v1: the pharmacist **selects the Encounter** (the prescription source)
and **records what is dispensed** — a `Dispense` (against `encounter_id`) with one or more medicine lines
(`medicine`, `quantity`), each decrementing stock atomically (§2). **Structured e-prescribing** (the doctor
entering structured drug orders, or parsing the Rx) is **deferred** — v1 links a dispense to a prescription
*reference* and the pharmacist enters the medicines. Pharmacy **references** the Encounter by id and reads
only the patient/facility via `EncounterDirectory` — it does **not** copy the encrypted Rx free-text into
pharmacy, so no clinical PII enters this module (ADR-0020/0021 need nothing new here).

**Role — a `PHARMACIST` role is added.** Applying the NURSE test (ADR-0023): dispensing is a **licensed,
genuinely distinct professional function** — not front-desk (RECEPTIONIST), not clinical documentation
(DOCTOR), not ward operations (NURSE). Unlike the deferred GROWTH role (which would have duplicated
RECEPTIONIST), PHARMACIST has a distinct scope (dispense + manage the medicine catalog/stock), so it earns
its own boundary. `canManagePharmacy = PHARMACIST or ORGADMIN` for catalog, stock-in, and dispensing.

### 4. Dispensed → billing — reuse the Invoice, `billing → pharmacy` (same as Encounter/IPD)
Dispensed medicines are billable on the **existing Invoice** (not a fork). Same one-way direction as the
other two triggers: **billing consumes a `MedicinesDispensed` event and reads the dispense via
`PharmacyDirectory`** (`billing → pharmacy`, verified by `ApplicationModules.verify()`). A dispense
**auto-drafts** a pharmacy invoice (one per dispense, `dispense_id`) with one **TAXABLE** line per medicine
(`quantity × unit price`, GST rate/HSN snapshotted at dispense) — **auto-draft, gate the issue** (ADR-0016).
Medicine lines exercise the same taxable CGST/SGST path ADR-0024 proved for bed charges. Idempotent: a
**`unique(dispense_id)`** on invoice, the duplicate's violation propagated out and swallowed by the listener
(ADR-0018/0024 discipline) — one invoice per dispense under redelivery.

To keep `billing → pharmacy` one-way and avoid a cycle, `PharmacyDirectory`'s line DTO carries
dependency-neutral fields (`taxable` boolean + `gstRatePercent` + `hsnSacCode`); billing maps `taxable` to
its own `TaxCategory` — pharmacy never imports billing.

### 5. GST — medicines are TAXABLE (placeholder rate, folded into the CA blocker)
Medicine HSN/SAC, GST rate, and taxable/exempt category are per-medicine **data** (set on the catalog item),
TAXABLE by default — **placeholders pending CA sign-off**, folded into the **existing GST/CA blocker A1**,
not a new one (ADR-0017 posture).

## Consequences
- **Positive:** the prescription→dispense→bill loop is closed; overselling is a database property (atomic
  decrement + `CHECK`), proven under real concurrency; dispensed medicines bill on the proven rail as
  TAXABLE lines; no clinical PII enters pharmacy (references, not copies).
- **Negative / accepted:** single-quantity stock (no batch/expiry) — **not safe for real dispensing until
  expiry/FEFO is built**; dispensing is manual entry against a free-text Rx (no structured e-prescribing).
- **Deferred (see `SPINE.md`):** batches + expiry (FEFO); purchase orders / supplier / procurement;
  structured e-prescribing; **drug-interaction / allergy checking**; **controlled-substance register /
  scheduling compliance**; batch recall; stock-take/reconciliation; reorder alerts; returns; facility- or
  batch-specific pricing.

## Patient-safety / regulatory — a real pre-launch gate (flagged)
**Drug-interaction & allergy checking** and **controlled-substance (narcotic) register & scheduling
compliance** are **patient-safety- and legally-sensitive** and require **real clinical/pharmacy/regulatory
input before a real pharmacy operates** — same posture as GST/CA and DPDP: technical capability does not
equal safety or legal compliance. Plus **expiry/batch tracking** (§1) is a safety prerequisite for real
dispensing. Recorded as a **hard pre-launch blocker** in `PRE_LAUNCH_BLOCKERS.md` (this slice proves the
inventory/dispense/billing mechanics; it is **not** a launch-ready pharmacy).

## Revisit when
Batch/expiry (FEFO) is built · structured e-prescribing lands · controlled-substance/drug-safety review is
scheduled · procurement/PO workflow is needed · facility/batch-specific medicine pricing is required.
