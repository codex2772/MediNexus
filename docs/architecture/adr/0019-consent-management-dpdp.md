# ADR-0019 — Consent Management: purpose-based DPDP consent, replacing the opt-out flag

**Status:** Accepted
**Date:** 2026-07-19
**Supersedes / Superseded by:** Retires the `do_not_contact` placeholder introduced in [ADR-0018 §3](0018-communication-sms-whatsapp.md)
**Related:** [0005](0005-multitenancy-rls.md) (RLS), [0006](0006-transactional-outbox-eventing.md) (event/audit rail), [0015](0015-lead-aggregate-and-conversion.md) (flagged consent as deferred), [0016](0016-encounter-to-billing-trigger.md) (append-only-history, derive-latest — the Payment model this reuses), [0018](0018-communication-sms-whatsapp.md) (the consent-gate being rewired)

## Context

The DPDP Act 2023 requires **consent that is specific and purpose-limited**, with an auditable record of when and how it was obtained or withdrawn (P5 — "everything auditable from commit #1", and the §8 DPDP framing). Three times we shipped less and flagged the gap:

- **ADR-0015** deferred "consent" for Lead/Growth.
- **ADR-0018 §3** added a single `do_not_contact` boolean on Lead and Patient, checked before every send, and stated plainly it was a **placeholder, not DPDP**.
- The placeholder itself was called out as debt.

The boolean has a real defect beyond "not granular": it is **one switch for two very different things**. A person who wants to stop *marketing* but still needs *appointment reminders* cannot be represented — opting out silences their reminders too. DPDP's purpose-limitation principle is exactly this distinction. This ADR pays the debt down to a genuinely purpose-based consent model.

**One clarification up front, to avoid a real conflation.** The original scope names two consent concepts and they are **not the same**:
- **This module = DPDP *data-processing* consent** for **the platform's own communications** (may we send this subject a marketing / treatment message?). It governs *our* processing.
- **ABDM Consent Manager** (§8.1) is a **separate national artifact** governing **health-record sharing over the ABDM network** (HIP/HIU, consent-artifact-gated data exchange). It is a different actor, a different data flow, and a different legal instrument. **ABDM Consent Manager integration remains deferred and separate** (ADR-0008 boundary). Nothing here touches it; do not let the shared word "consent" merge them.

## Decision

**Build (a): purpose-based granular `ConsentRecord`s** — one record per consent event, per `(subject, purpose)`, append-only, with the *effective* status derived from the latest record. This is the right scope: genuinely DPDP-aligned (specific, purpose-limited, audit-trailed) **without** building a rights-request portal that has no UI to sit behind yet.

### Model
- **Purposes (v1):** `MARKETING_COMMUNICATION` and `TREATMENT_COMMUNICATION` — modelled as **genuinely separate purposes**. A manual Lead follow-up is marketing; an appointment/billing reminder is treatment/transactional. Withdrawing one does not touch the other.
- **Subject:** a Lead **or** a Patient (`subjectType` + `subjectId`) — the same one-or-the-other pattern as Communication's `MessageRequest`.
- **Append-only history, derive-latest (reuse ADR-0016's Payment reasoning):** a subject accumulates many `ConsentRecord`s per purpose over time; effective status = the **latest** record's status for that `(subject, purpose)`. **Withdrawal never overwrites or deletes prior grants** — a past send made while consent was live was lawful, and the evidence of it must survive. History is the compliance record; overwriting it would destroy exactly what DPDP asks us to keep.
- **`capturedVia`** (`RECEPTION_VERBAL`, `DIGITAL_FORM`, `WHATSAPP_OPT_IN`, `MIGRATED_LEGACY`), **`capturedBy`** (staff user, nullable for migrated rows), **`noticeVersion`** (a version *tag* recording which notice text was in effect — we record *which*, we do **not** build notice-content management), and a timestamp. Tenant-scoped, RLS-protected, on the same rails as every prior module.
- **Consent is tenant-level, not facility-level.** The data fiduciary under DPDP is the organisation, not a clinic location, so a `ConsentRecord` has no `facility_id`. (The capture/withdraw *actions* still carry the acting facility purely for the ABAC "can act here" check — same `canManageLead` pattern — but it is not part of consent identity.)

### The v1 gate is opt-out-preserving, and that is a deliberate, flagged choice
The effective check is **`mayContact(subject, purpose)` = the latest record for that purpose is not `WITHDRAWN`** — i.e. **absence of any record permits sending**. This preserves today's behaviour (the boolean defaulted to contactable) and is what the data migration implies (we migrate only the opt-outs). It is **not** strict opt-in. Strict opt-in — *no send without an affirmative `GRANTED` record* — is the DPDP end-state, but adopting it now would silently **block all communication** for every existing subject, because we do not yet capture consent at every point a Lead/Patient is created. **Flagged, not silently resolved:** strict opt-in is deferred behind "consent capture wired into every subject-creation entry point" (Revisit trigger below).

### "Withdrawal as easy as granting" — partially satisfied, honestly
DPDP requires withdrawal to be as easy as granting. Here it is — **for staff**: the same role captures and withdraws through symmetric endpoints. It is **not** self-service for the data principal, because there is no patient-facing portal yet. **Partially satisfied, flagged**, with a Revisit trigger tied to that portal.

### Rejected / deferred alternatives
- **(b) Keep the single `do_not_contact` boolean** — rejected; it cannot express purpose limitation, the specific DPDP requirement, and conflates marketing with transactional messaging.
- **(c) Full DPDP "Consent Manager"-grade artifact** — notice-content versioning/management, formal **Data Principal Rights** request handling (access/correction/erasure), grievance-redressal workflow. **Not rejected on principle — deferred**, because each piece needs a surface we don't have yet (self-service UI, a designated grievance officer, a records-request pipeline). Building the machinery before the surface is speculative. **Triggers to build (c):** a patient-facing portal ships (→ self-service withdrawal + rights requests); we designate a grievance officer (→ redressal workflow); notice text needs to change materially or go multi-language (→ notice-content management, superseding the version *tag*).

## Consequences
- **Positive:** purpose-limited consent with a preserved history and an audit trail that *is* the compliance evidence (§6). Communication now gates on real, per-purpose consent state. `do_not_contact` is gone — single source of truth. Marketing opt-outs are preserved across the migration; treatment reminders are correctly decoupled from marketing opt-outs.
- **Negative / accepted:** the gate is still opt-out-preserving (not strict opt-in); withdrawal is staff-mediated, not self-service; `noticeVersion` is a tag, not managed content; consent is not yet expiry/renewal-aware.
- **Behaviour change, stated (not silent):** a subject who had `do_not_contact = true` and therefore received **no** messages will, post-migration, still be blocked from **marketing** but will **again receive treatment reminders**. This is the intended purpose-separation — the old flag over-blocked — and is called out here and in `SPINE.md` rather than shipped silently.

## Legal-review flag (same posture as GST/CA and DLT/WhatsApp)
This makes purpose-based consent tracking **technically possible**. It does **not** by itself constitute a complete DPDP compliance program. **Actual notice text, grievance-officer designation, breach-notification process, data-principal-rights handling, and any required registration must be reviewed by qualified legal counsel** before this is relied upon as compliance evidence in practice. Recorded here and in `SPINE.md`.

## Revisit when
A patient-facing portal ships (self-service withdrawal + rights requests → strict opt-in becomes viable) · consent capture is wired into every subject-creation entry point · a grievance officer is designated · notice text needs managed/multi-language content · ABDM HIP/HIU data-sharing is scheduled (that is ABDM Consent Manager, a **separate** build).
