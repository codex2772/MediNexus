# ADR-0024 — IPD billing: bed-day charges accrued at discharge, on the existing invoice

**Status:** Accepted
**Date:** 2026-07-21
**Related:** [0023](0023-ipd-bed-occupancy.md) (the occupancy/BedAssignment seam this consumes), [0016](0016-encounter-to-billing-trigger.md) (auto-draft/gate-issue + `billing → source` direction, reused verbatim), [0017](0017-gst-tax-invoicing.md) (GST — bed charges are the first **TAXABLE** supply; CA-review posture), [0018](0018-communication-sms-whatsapp.md) (idempotency: the DB rejects the second writer), [0020](0020-pii-phi-field-encryption.md)/[0021](0021-audit-event-pii-minimization.md) (encryption/event-PII rules).

## Context

ADR-0023 built inpatient occupancy and left an explicit **reserved seam**: `BedAssignment.from_ts/to_ts`
provides the length-of-stay basis for charges. This ADR turns a stay into money — **on the existing
Invoice, not a new billing system** — and, in doing so, exercises the ADR-0017 **taxable** CGST/SGST path
for the first time (the consultation line is EXEMPT, so that arithmetic has never actually run).

## Decision

### 1. Accrual — (a) compute at discharge from the BedAssignment history
On discharge, sum bed-days per segment across the whole stay (including transfers between ward types) and
produce line items. **One computation, at the natural finalization point.**

**Rejected for v1: (b) continuous/daily accrual** (a scheduled poster posting a charge per bed-day as the
stay progresses). It's a real need for interim/part-payment billing, but it adds a **second time-based job**
(like the reminder poller) with its **own idempotency burden** (one charge per `(admission, bed-day-date)`)
— cost we don't take on before it's needed. **Explicit trigger to build (b):** long stays (e.g. extended
ICU) that must be **interim-billed / part-paid before discharge**, or a payer that requires daily posting.
Until then, discharge-time accrual is right: most inpatient billing finalizes at discharge, and it avoids a
second poller + concurrency proof.

### 2. Tariff — a per-`(facility, ward-type)` bed-day rate, as data (not hardcoded)
Bed-day rates live in a tenant/facility-scoped, RLS-protected **`bed_day_tariff`** table keyed by
`(facility, ward_type)` — GENERAL/ICU/PRIVATE (ADR-0023) rightly differ. Where no row exists, sensible
**config defaults** apply, so the system works out of the box while a real rate schedule slots in. Tariffs
are managed by ORGADMIN/finance and every change is audited.

### 3. Day-counting — a stated, deliberate rule (flagged for confirmation)
**Each segment is charged `bedDays = max(1, ceil(duration / 24h))`** — any started 24-hour period of
occupancy in a ward counts as a full bed-day for **that** ward; a stay shorter than a day is one day. Per
**segment**, so a stay spanning GENERAL then ICU yields **two differently-rated line items** (3×GENERAL-rate
+ 2×ICU-rate), never one averaged charge.

**⚠ The transfer-boundary consequence, stated not hidden:** because each segment rounds up independently, a
transfer within the same 24-hour window can charge a bed-day to **both** wards (each held the bed that
period). That is a genuine **business-policy / CA-confirmation** question (charge both wards, apportion, or
assign the transfer day to one) — this is exactly the billing-arithmetic ambiguity that causes disputes, so
it is a **flagged confirmation item**, not silently baked in. v1 charges each segment's started day.

### 4. Wire into the existing billing, one-way `billing → ipd` (reuse ADR-0016)
Reuse the **same `Invoice`/`InvoiceLineItem`/`Payment`** aggregate — an inpatient invoice is just an Invoice
with bed-day lines and an `admission_id` instead of an `encounter_id`. The cross-module direction is the
**same as Encounter→Billing**: **billing consumes the `PatientDischarged` event (ipd) and reads occupancy
via a new `IpdDirectory` public API** (`billing → ipd`, one-way, verified by `ApplicationModules.verify()`).
**Auto-draft on discharge, human-gate the issue** — exactly ADR-0016's "automate the reversible step
(DRAFT), gate the irreversible one (ISSUE)." We do **not** auto-issue.

### 5. GST — bed charges are TAXABLE (first real exercise of the ADR-0017 path)
Unlike the EXEMPT consultation, bed-day lines are **TAXABLE**, so they run the per-line
`gstPaise = amount × rate / 100`, `CGST = gst/2`, `SGST = gst − CGST` that ISSUE sums — code that has never
actually produced a non-zero split. A **mixed** invoice (taxable bed charges + an exempt line) must total
`lineTotal + ΣCGST + ΣSGST`. Proven by a test, not assumed.

### 6. Idempotency — one invoice per discharge, structurally (reuse ADR-0018)
Discharge is at-least-once (Modulith), so charge generation must be idempotent: a **partial-unique index
`invoice(tenant_id, admission_id) WHERE admission_id IS NOT NULL`** makes a second inpatient invoice for the
same admission impossible. The generator flushes the invoice insert and lets a duplicate's
`DataIntegrityViolationException` **propagate out of its transaction** (the listener/caller swallows it as
"already generated") — the same "DB rejects the second writer, caught after rollback" discipline as the
reminder (ADR-0018), avoiding the catch-inside-the-same-tx pitfall. Proven under concurrent invocation.

## Consequences
- **Positive:** inpatient stays become invoices on the proven billing rail; per-ward-type rating from the
  occupancy history; the taxable GST path is finally exercised and proven; one-invoice-per-discharge is a
  database property; tariffs are data, not code.
- **Negative / accepted:** discharge-time-only (no interim billing yet, §1); the transfer-day rounding is a
  flagged policy choice; bed-charge GST treatment (rate/category/thresholds) is placeholder pending CA
  review (folded into the existing GST/CA blocker, not a parallel one).
- **Deferred (see `SPINE.md`):** interim/daily accrual (§1b); package/procedure charges beyond bed-days;
  pharmacy/lab/consumables during stay; insurance/TPA inpatient claims; estimate-vs-final reconciliation;
  discounts/concessions.

## NOT tax advice — folded into the existing GST/CA blocker
Bed-day **rates, HSN/SAC, GST rate/category, and any room-category exemption thresholds** are **placeholders
pending CA / tax-consultant sign-off** — same posture as ADR-0017's consultation SAC. The **day-counting
rule** (§3, incl. transfer-day handling) is a **business-policy confirmation** item. Both are recorded in
`PRE_LAUNCH_BLOCKERS.md` under the existing **GST/CA** blocker (not a new one).

## Revisit when
Interim/part-payment billing is required (build §1b, a daily accrual poster) · package/procedure/pharmacy
charges are added to the inpatient bill · the CA sets real room-category GST treatment (update tariff
defaults + the day-counting policy) · insurance/TPA inpatient claims need the diagnosis/stay detail.
