# ADR-0021 — Keep PII/PHI out of the audit trail and event payloads

**Status:** Accepted
**Date:** 2026-07-19
**Related:** [0006](0006-transactional-outbox-eventing.md) (the event registry — the second durable sink), [0016](0016-encounter-to-billing-trigger.md) (billing reads encounter via its public API — the pattern reused here), [0020](0020-pii-phi-field-encryption.md) (the encryption scope this closes the shadow copy of). Closes the residual flagged in ADR-0020 §Consequences.

## Context

ADR-0020 encrypted PII/PHI **columns** at rest, but left an explicit residual: the **audit trail and
event payloads still carried the same values in plaintext**, so the very data we encrypted had an
unencrypted shadow copy. That defeats the point — an attacker reading the raw DB finds the clinical
content in the audit tables even though the source column is ciphertext.

**There are two durable sinks, and both must end up plaintext-free:**
1. **`audit_log.new_state`** (JSONB) — our `AuditEventListener` writes `event.newState()` here.
2. **`event_publication.serialized_event`** (TEXT) — Spring Modulith's Event Publication Registry
   (ADR-0006) serializes the **entire event object** — its fields *and* its `newState` map — here for
   durable at-least-once delivery. Completed publications are retained by default. **This is easy to miss:
   fixing only the audit listener would leave the event registry as a plaintext copy.**

### Step 1 inventory — exactly what leaked (scoped to ADR-0020's encrypted fields)
| Where | Field(s) | Sink(s) |
|-------|----------|---------|
| `PatientRegistered` event field `fullName` | patient name | event_publication |
| `PatientRegistered` newState `fullName`, `phone` | patient name + phone | event_publication + audit_log |
| `LeadCaptured` event field `contactName` | lead name | event_publication |
| `EncounterCompleted` event field `diagnosisCode` | diagnosis | event_publication |
| `EncounterCompleted` newState `diagnosisCode` | diagnosis | event_publication + audit_log |
| **`invoice_line_item.description`** built as `"Consultation (J06.9)"` | diagnosis embedded in the billing line | a plaintext **column** (found while tracing billing's use of the diagnosis) |

Everything else was already clean: scheduling/consent/payment/message events carry only ids, enums,
amounts, timestamps; `FacilityRegistered.gstin` and supplier fields are the clinic's *own* public tax
identity (not PII, ADR-0020); `InvoiceCreated`/`InvoiceIssued`/`PaymentRecorded` carry no recipient name.
(Out of ADR-0020's scope but noted: `UserCreated.email`/`displayName` is **staff** identity, a separate
concern — the §4 redactor covers it in `audit_log` incidentally, but the iam event field is not addressed here.)

## Decision

### Per-field call: (b) omit PII from event payloads; consumers read the source via its public API
For **every** field above: **the event no longer carries the value.** The audit trail records *that* a
patient was registered / a lead captured / an encounter completed — by whom, when, against which entity id
— **not the sensitive value**. The value lives, encrypted, in the source table (ADR-0020); anyone who needs
it reads it there.

- **Why not (a) ciphertext in the payload:** no current consumer needs any of these values from the event,
  so carrying ciphertext would persist an unnecessary encrypted shadow copy in both sinks. Don't duplicate
  data you don't need. *(a) is kept as a documented fallback — reuse `FieldCipher` — for a hypothetical
  future async consumer that needs a value it can't look up, e.g. because the source row may be gone by the
  time it runs. Unused today.)*
- **Why not (c) plaintext-in-event-but-encrypt-only-audit:** this is the tempting one, and it is **wrong
  because of sink #2.** The event object is serialized verbatim into `event_publication`; "plaintext in the
  event" is plaintext on disk **regardless** of what the audit listener does. (c) cannot close the leak.

### The billing in-flight distinction (stated explicitly, as Step 2 asked)
Billing was the one place that read the decrypted diagnosis — and inspection showed **its only use was to
embed the diagnosis into the invoice line description** (`"Consultation (J06.9)"`), a persistent
plaintext column. So the "billing legitimately needs plaintext in-flight" hypothesis, traced to ground,
was **billing creating a second shadow copy**. Resolution:
- The invoice line now describes **the service** (`"Consultation"`), not the diagnosis. A financial
  document that may be shared should not embed the clinical diagnosis; if diagnosis-on-invoice is ever
  required (e.g. insurance claims, deferred), it must be rendered from the **encrypted** source at
  render time, never copied into an unencrypted column.
- The **legitimate pattern remains**: a consumer that needs a decrypted value reads it **in-flight, in
  memory**, via the source module's public API (`EncounterDirectory` returns the decrypted value
  transiently) — that is *not* a shadow copy and is fine. The rule is precise: **in-flight decrypted
  reads via an API are allowed; persisting a decrypted value into any durable sink (event, audit, or an
  unencrypted column) is not.**

### Generic safety net at the audit-capture layer (Step 4)
Removing the fields fixes today's events. To stop this **class** of bug recurring, a `PiiSnapshotRedactor`
sits in the `AuditEventListener` and redacts a known set of sensitive keys (name/phone/email/clinical
notes/diagnosis/prescription/recipient-name/display-name/address) from `new_state` **before it is
persisted** — one place, covering every current and future module's audit snapshots. Over-redaction is the
safe failure mode (a benign field sharing a sensitive key name is redacted; the audit still records the
action). **Honest limit (Step 8):** this net protects `audit_log` only. It **cannot** protect
`event_publication`, whose row is written by the framework *before* the listener runs. `event_publication`
cleanliness therefore rests on the **convention that events carry no PII plaintext** — enforced now for all
events and by the raw-SQL test (Step 5), but **not** by an enforced serialization guard. A future module
that puts PII in an event field would leak `event_publication` and would not be caught generically — that
gap is flagged, not silently resolved.

## Consequences
- **Positive:** the encrypted fields no longer have a plaintext shadow copy in either durable sink; the
  diagnosis no longer leaks into the billing line; the audit layer is future-proofed for `audit_log`; the
  audit trail still proves who/what/when (its actual job). Billing unchanged functionally (still auto-drafts
  the consultation line; still reads the encounter via its API).
- **Negative / accepted:** the audit trail no longer stores the *value* that changed (by design — read the
  encrypted source if you need it); `event_publication` future-proofing is convention + test, not an
  enforced guard; over-redaction possible in `audit_log` (safe).

## Deferred / flagged
- **Enforced `event_publication` guard** for future modules (annotate-PII + serializer, or an all-events
  reflection test) — not built; convention + Step-5 test for now.
- **Staff-identity PII** in iam events (`UserCreated.email`/`displayName`) — out of ADR-0020's patient-data
  scope; redactor covers it in `audit_log`, the event field is not addressed.
- **`message_request.recipient_phone`/`rendered_content`, `lead_contact_log.note`** — plaintext columns
  already deferred in ADR-0020; unchanged here.

## Revisit when
A future module needs a PII value in an async event that can't be looked up (adopt the (a) encrypt-in-payload
fallback) · we want an enforced (not convention-based) guard against PII in `event_publication` · staff-PII
minimization is scheduled.
