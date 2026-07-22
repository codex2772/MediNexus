# Reviewer-Prep Package — the eight external sign-offs that gate a real pilot

**What this is.** Clinova's engineering has surfaced **eight hard launch blockers** (A1–A8 in
[`../PRE_LAUNCH_BLOCKERS.md`](../PRE_LAUNCH_BLOCKERS.md)) that **cannot be closed by writing code** — each
needs a real human expert (a CA, a lawyer, a telecom ops owner, a clinician) to review and sign off. This
folder turns those internal engineering flags into **self-contained, expert-facing briefs** so each
reviewer can start their clock **in parallel**, today.

Each brief stands alone: a reviewer who has never seen the codebase (and never will) can read their brief in
~10 minutes and know exactly what the system does, the concrete question they must answer, and the deliverable
that closes the blocker.

---

## The blunt position

The platform is **functionally built** across its v1 modules — identity/RBAC, tenant isolation (RLS),
scheduling, leads, the clinical-lite encounter, billing with structurally-correct GST tax invoicing,
SMS/WhatsApp communication, purpose-based DPDP consent, PII/PHI encryption at rest, IPD/beds with inpatient
billing, pharmacy dispensing, and lab ordering→results→billing — all on a proven event/audit/RLS spine.

**But it cannot legally or safely, to a real patient:**
- **issue an invoice** (consultation, bed-day, medicine, or lab) — until a **CA** signs off the tax treatment;
- **send an SMS or WhatsApp** — until **TRAI DLT / Meta** registrations are approved;
- **rely on its consent records as DPDP compliance** — until **legal counsel** reviews the program;
- **dispense a drug** or **rely on it for critical lab results** — until **clinicians/regulators** sign off.

These eight are **external-lead-time items**: they gate a pilot **independently of any further engineering**.
Several — **DLT/WhatsApp registration and CA review in particular** — have real calendar lead time (external
approvals, professional review turnaround). **They should start now, not after more building.**

---

## The eight blockers, by owner

| # | Blocker | Owner (reviewer) | One-line status | Brief |
|---|---------|------------------|-----------------|-------|
| **A1** | GST tax treatment on all four billable lines (consultation, bed-day, medicine, lab) + bed-day counting / transfer-day policy | **CA / tax consultant** (+ hospital finance for day-counting) | Structurally-correct invoices built; every HSN/SAC, rate, and exempt/taxable call is an **unreviewed placeholder** | [ca-tax-review.md](ca-tax-review.md) |
| **A2** | SMS sender + template **DLT registration** | **Telecom / messaging ops** | Sends to a logging stub only; templates are illustrative, **unregistered** | [messaging-registration.md](messaging-registration.md) |
| **A3** | WhatsApp **Meta template approval** | **Telecom / messaging ops (+ BSP)** | Same stub; no Meta-approved templates | [messaging-registration.md](messaging-registration.md) |
| **A4** | DPDP **consent program** (notice text, grievance officer, breach process, rights handling) | **DPDP / legal counsel** | Purpose-based consent tracking built; **not a complete compliance program** | [dpdp-privacy-review.md](dpdp-privacy-review.md) |
| **A5** | Sign-off on the **opt-out-preserving consent-migration reasoning** | **DPDP / legal counsel** | Migrated previously-blocked people **resume treatment reminders**; absence-of-record = permission — **needs explicit ruling** | [dpdp-privacy-review.md](dpdp-privacy-review.md) |
| **A6** | **AI-provider DPA** before any patient data reaches a model | **Legal (DPA)** | **Dormant** — AI tier not built; gate the moment AI-on-PHI is switched on | [dpdp-privacy-review.md](dpdp-privacy-review.md) |
| **A7** | Pharmacy **drug-interaction/allergy checking + controlled-substance (NDPS) register** | **Clinical pharmacologist + pharmacy/NDPS counsel** | Dispensing loop built; **no safety checking, no controlled-substance register** — unsafe/unlawful for real dispensing | [clinical-safety-review.md](clinical-safety-review.md) |
| **A8** | Lab **critical-value alerting / acknowledgement workflow** | **Clinical lead / lab director** | Results can be flagged `CRITICAL` but **nothing alerts a clinician** — patient-safety gap | [clinical-safety-review.md](clinical-safety-review.md) |

**Four reviewer groups:** CA/tax (A1) · DPDP counsel (A4, A5, A6) · Messaging ops (A2, A3) · Clinical/regulatory (A7, A8).

---

## What this package does **not** cover (read this — "clear these eight and we launch" is false)

This package covers the **eight hard, human-sign-off blockers (bucket A) only.** A real launch is **also**
gated by engineering work that is *ours to build* and by known limitations — tracked separately in
[`../PRE_LAUNCH_BLOCKERS.md`](../PRE_LAUNCH_BLOCKERS.md). Clearing A1–A8 is **necessary but not sufficient.**

Specifically still outstanding, and **not** part of any expert review here:

- **Bucket B — engineering pre-launch (also launch-gating, resolvable by us):** production auth-key/secret
  management (B1); edge wildcard DNS + TLS + host-routing on which tenant isolation depends (B2); the
  **residual** cloud-KMS binding, automated key rotation, TDE, and the event-serialization guard on top of
  the built encryption (B3); backups / disaster recovery (B4); observability + event-delivery failure
  handling (B5); the **frontend — which does not exist** (B6); wiring the real message provider (B7);
  the onboarding data importer (B8); supply-chain security (B9).
- **Bucket C — known v1 limitations (documented, safe to ship, keep visible):** e.g. exact-phone-only
  dedupe, unguarded overpayment, GST edge gaps (address/rounding/no-PDF), pharmacy single-quantity stock
  with no batch/expiry, and others.
- **Bucket D — deferred scope (the acknowledged roadmap):** analytics dashboard, AI copilots, ABDM interop,
  deeper EMR, and more.

**Do not read this package as "resolve A1–A8 and go live."** Bucket B contains genuine launch gates (there
is no usable frontend yet, for one). The true dependency is: **A (these eight) *and* the launch-gating parts
of B** must be closed before a real pilot. This package exists to get the **A-bucket external clocks
running in parallel** while B is built — because A's lead time is outside our control and B's is not.

---

## When a blocker is resolved

Per the standing rule in `../PRE_LAUNCH_BLOCKERS.md`: when a reviewer signs off, update **both** the source
ADR/`PRE_LAUNCH_BLOCKERS.md` entry **and** the corresponding brief in this folder, and record the sign-off
(who, when, what was decided) so the two never drift.
