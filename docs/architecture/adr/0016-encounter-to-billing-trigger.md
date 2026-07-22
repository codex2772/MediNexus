# ADR-0016: Encounter → Billing Trigger, and the Auto-Draft Safety Boundary

## Status
Accepted

## Context
This slice closes ADR-0001's revenue loop: a completed clinical Encounter must produce an Invoice, and
front-desk staff record payment against it. The design question is **what triggers invoice creation** —
and, underneath it, **how much of a financial document we are willing to generate without a human in the
loop.** Revenue leakage (visits that never get billed) is one of the exact pains ADR-0001 targets, so
missing bills is a real cost; but auto-generating *finalized* financial/legal documents without review
is its own risk (especially in India, where a tax invoice has legal weight — §8, and see Step 8 below).

## Decision
**Event-driven: completing an Encounter emits `EncounterCompleted`; a listener in the `billing` module
consumes it and auto-creates a `DRAFT` invoice** (a consultation-fee line item pre-added). This runs on
the same Spring Modulith event/audit rail as every prior cross-module flow (ADR-0006).

**The safety boundary is DRAFT-vs-ISSUED, and it is the whole point of choosing auto-draft:**
- A **DRAFT** invoice is an internal work-in-progress, not a document issued to the patient and **not
  payable**. Auto-creating it is safe: it removes manual re-entry, guarantees every completed encounter
  has a bill started (no leakage), and commits nothing.
- Making the invoice **ISSUED** (final, patient-facing, payable) requires an explicit **human action** by
  billing staff. That is the human checkpoint. Payments can only be recorded against an ISSUED invoice.
- So we **automate the draft, gate the issue.** Auto-*issuing* an invoice, or auto-*posting a charge*,
  would be the wrong call — it would remove the human review of a financial/legal document. Concretely:
  auto-drafting a ₹500 consultation line is safe because a person still confirms and issues it;
  auto-issuing a GST tax invoice to a patient with no review is not.

Dependency direction is one-way: **`billing → encounter`'s public API** (`EncounterDirectory` to read
patient/facility/diagnosis for the line item); `encounter` has zero knowledge of `billing`. Enforced by
`ApplicationModules.verify()`, exactly like `lead → patient` (ADR-0015).

### Encounter immutability (stated deliberately)
Once an Encounter is **COMPLETED it is immutable** — there is no update endpoint after completion. This
is a **clinical-record-integrity constraint, not an oversight**: a signed clinical record must not be
silently editable. Corrections are made by **amendments/addenda**, which are a deferred follow-up (a new
versioned addendum record), not by mutating the completed encounter. Completion is also the event that
triggers billing, so it is a genuine sign-off action.

## Alternatives Considered

**(a) Event-driven auto-DRAFT (chosen).**
Matches the event-driven philosophy the platform is built on and, more importantly, is *safe because of
the DRAFT/ISSUED split* above — it automates only the reversible, non-final step. It eliminates the
double-entry and the leakage risk of relying on staff to remember to bill. Cost: eventual consistency
(the draft appears shortly after completion, via the async listener) and a `billing → encounter`
dependency (verified, one-way).

**(b) Manual: billing staff create the invoice explicitly, referencing a completed encounter.**
Rejected as the trigger. It reintroduces exactly the manual step and leakage risk ADR-0001 is trying to
remove — a completed visit with no invoice until someone remembers. It is *not* rejected on principle
that "manual financial actions are bad" — indeed the **issue** step is deliberately manual for the safety
reason above. The call is: **automate the draft (safe, reversible), keep the issue manual (the real
financial checkpoint).** Manual-only draft creation would move the automation boundary to the wrong place.

## Consequences

**Benefits:**
- Every completed encounter has a draft invoice — no leakage from forgotten billing.
- The human checkpoint is preserved where it matters (issue), not where it doesn't (draft).
- Reuses the proven event/audit rail; `billing → encounter` is a clean, verified one-way dependency.

**Tradeoffs / debt we accept:**
- Eventual consistency: the draft is created by an async listener after the completion transaction
  commits (the listener re-binds tenant onto its connection, ADR-0005 async pattern). A UI must expect
  the invoice to appear a moment later.
- At-least-once delivery: the listener is **idempotent** (skips if an invoice already exists for the
  encounter) so a redelivery can't create two drafts.
- **GST/tax is NOT implemented and is a pre-launch blocker, not a backlog nicety** — see Step 8 / below.

## GST / tax compliance — deferred, but a *blocker* (Step 8)
Indian medical invoicing has real GST obligations (tax computation, GST-compliant invoice
number/format, GSTIN, HSN/SAC where applicable). This slice implements **none** of it: amounts are plain
integer paise line items with no tax lines and no compliant formatting. This is recorded as a
**compliance gap with a hard Revisit trigger: before any invoice is *issued* to an actual patient**, not
merely a deferred feature. An ISSUED invoice here is not a legal tax invoice.

## Revisit When
- **Before issuing a real invoice to a real patient** — implement GST tax lines + compliant invoice
  formatting/numbering + GSTIN/HSN. Hard blocker.
- Encounter **amendments/addenda** are needed — add a versioned addendum record (the completed encounter
  stays immutable).
- Auto-issue or estimates/packages/insurance change where the human checkpoint sits — reconsider the
  draft/issue boundary deliberately.
