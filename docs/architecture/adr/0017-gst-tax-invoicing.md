# ADR-0017: GST Tax Invoicing — Build the Core, Integrate the Compliance Edge Later

## Status
Accepted

## Context
ADR-0016 shipped the money loop but recorded **GST/tax as a hard pre-launch blocker**: an ISSUED invoice
was not a legal tax invoice. This ADR closes that gap to the point where an ISSUED invoice is a
**structurally correct GST tax invoice** — right fields, right sequential numbering, right tax split —
building directly on ADR-0016's *draft/issue* boundary.

Two things make this a different risk category from earlier "avoid a dependency" calls (Redis in
ADR-0006, the IdP in ADR-0012): **getting tax wrong has legal consequences, not a performance cost**,
and **a gap in a legal invoice-number sequence is a compliance violation the instant it happens** — it
cannot be repaired by retry after the fact. So neither the build-vs-integrate call nor the numbering
mechanism can be decided by reflex ("fewer dependencies", "prefer optimistic").

## Decision

### Build-vs-integrate (Step 1): **hybrid (c)** — build the core in-house, leave a seam for a compliance API
- **Build in-house now:** the GST-compliant **data model** (GSTIN/legal entity per facility, HSN/SAC +
  tax category + rate per line, CGST/SGST on the invoice), **gap-free sequential numbering**, and the
  **compliant invoice representation**. An invoice is our product's own output — its structure and
  numbering are core product surface we must own, not outsource, and adding a vendor + cost before we
  even issue real invoices is premature.
- **Leave the door open (not built) for a third-party compliance API** specifically for the parts that
  are genuine *ongoing compliance-data burdens* rather than product structure: **(i) rate-table
  maintenance** (HSN/SAC → rate mappings change with GST notifications — a vendor tracks these better
  and reduces legal exposure) and **(ii) e-invoicing IRN + dynamic QR** (mandatory only above turnover
  thresholds; a real IRP integration). These are deferred behind a clear trigger (below).
- **Why not pure build (a):** rate upkeep and e-invoicing are exactly where a vendor lowers *legal* risk,
  and this is a legal-risk domain — the "no dependency" reflex would be the wrong lens.
- **Why not integrate now (b):** we can't outsource the structure of our own invoice, and a paid vendor
  dependency before real invoicing exists is premature.

### Sequential numbering (Step 3): **atomic locked counter, committed with the issue — NOT a SEQUENCE**
GST requires invoice numbers **sequential, gap-free, per GSTIN, per financial year (Apr–Mar)**. A
Postgres `SEQUENCE` is **unsafe** here: `nextval()` burns a number that is **not returned on rollback**,
so an issue transaction that rolls back leaves a permanent gap — a real compliance violation, not an
aesthetic one. Instead we use a **per-`(tenant, facility_gstin, financial_year)` counter row**,
incremented via an atomic `INSERT … ON CONFLICT (…) DO UPDATE SET last_number = last_number + 1
RETURNING last_number` — a **row-locked increment that runs inside the issue transaction**. On rollback
the increment is undone (the number is reused by the next issue → no gap); concurrent issues serialize
on the conflicting row's lock (→ no duplicate).

**This is a deliberate break from the project's general optimistic/no-lock philosophy** (ADR-0014's
version-guarded booking, Lead's append-only payments). The justification is precise: invoice issuance is
a **low-frequency, human-gated** action (nothing like the slot-booking hot path), so the throughput cost
of pessimistic serialization is irrelevant — and, unlike a booking race, **a gap in the legal sequence
is unrecoverable**, so optimistic-retry-after-the-fact cannot fix it. Correctness dominates throughput
here; that inverts the earlier trade-off on purpose.

### Numbering assignment point (Step 2): **only at ISSUE, never at DRAFT**
The legal sequential number is assigned at the `DRAFT → ISSUED` transition, never at draft creation.
This is the direct technical consequence of ADR-0016's "gate the issue": a DRAFT can be abandoned, and
an abandoned draft must not consume a legal number. Numbers exist only for issued invoices, so the
sequence has no gaps from discarded drafts.

### Tax model (Step 2): intra-state CGST/SGST for v1; IGST deferred
- **Facility-level GST registration.** GST registration is **state-wise**, so GSTIN + legal name +
  address + state code live on **Facility**, not tenant-global. One GSTIN per facility (v1); shared-GSTIN
  facility grouping is deferred.
- Per **line item**: `hsnSacCode`, `taxCategory ∈ {EXEMPT, TAXABLE}`, `gstRatePercent` — configurable
  data, not hardcoded logic. The auto consultation line defaults to **EXEMPT** (healthcare consultation
  is broadly GST-exempt in India) but the model fully supports TAXABLE lines for future non-exempt
  services.
- **CGST + SGST**, computed from taxable lines **at issue** and snapshotted onto the invoice, assuming
  **intra-state supply** (supplier state == place of supply). **IGST / inter-state is explicitly
  deferred** because it requires the recipient's state (place-of-supply determination), which for B2C
  consultations we generally don't capture; building it now (e.g. speculatively for future
  cross-state telemedicine) would be guessing. Revisit before multi-state operations or telemedicine.
- Supplier details (GSTIN/legal name/address) and place of supply are **snapshotted onto the invoice at
  issue**, so the legal document is immutable even if the facility's registration later changes.

## Consequences

**Benefits:**
- An ISSUED invoice carries every field a GST tax invoice legally needs (number, date, supplier
  GSTIN/name/address, recipient, per-line HSN/SAC + taxable value + rate + CGST/SGST, totals, place of
  supply) — structurally complete.
- Numbering is gap-free and rollback-safe by construction, proven under concurrency.
- The core is ours; the compliance edge (rate tables, e-invoicing) can be integrated later without
  rearchitecting.

**Tradeoffs / debt we accept:**
- A pessimistic counter lock at issue — accepted, because issuance is low-frequency and gap-freeness is
  non-negotiable.
- **Recipient address is absent** (Patient stays thin per ADR-0001 — no address). Fine for small-value
  **B2C** consultations where it isn't legally required; **B2B / high-value (> ₹50,000) invoices would
  need it** — flagged.
- Rounding is simple integer-paise arithmetic (CGST = gst/2, SGST = gst − CGST, so no paise is lost);
  formal GST rounding rules are not modelled.
- **PDF/print template is a fast-follow, not built** — structurally correct data is the bar this session.

## NOT tax advice — CA/tax review is mandatory (Step 9)
This makes GST-compliant invoicing **technically possible**. It **does not constitute tax advice.**
**Actual HSN/SAC assignment, rate correctness, and exemption categorisation MUST be reviewed and signed
off by a qualified CA / tax consultant before any invoice is issued to a real patient.** The default
consultation SAC and EXEMPT categorisation in code are **placeholders pending that review**. This is the
same posture as the DPDP/legal framing from the first architecture session: flag, don't imply a
certainty we don't have.

## Deferred (Step 9)
E-invoicing / IRN generation + dynamic QR (mandatory only above turnover thresholds), credit/debit notes,
reverse charge, TDS/TCS, GSTR return-filing integration, IGST / inter-state supply, formal GST rounding,
multi-facility shared-GSTIN grouping, PDF/print template.

## Revisit When
- **Before issuing any invoice to a real patient** — CA/tax sign-off on HSN/SAC, rates, exemptions.
- **Turnover crosses the e-invoicing threshold** — integrate an IRP/e-invoicing API (IRN + QR).
- **Multi-state operations or telemedicine** — implement IGST / place-of-supply from recipient state.
- **Rate-table maintenance becomes a burden** — adopt a compliance API for HSN/SAC → rate mappings.
