# DPDP / Privacy Counsel Review — consent, migration reasoning, and AI data processing

**Reviewer:** DPDP / data-protection legal counsel
**Blockers covered:** A4 (consent program), A5 (consent-migration reasoning), A6 (AI data-processing agreement — dormant)
**Read time:** ~12 minutes · self-contained

---

## What this system does with personal data, in one paragraph

Clinova is clinic software that stores patient and enquiry ("lead") personal data and sends them
WhatsApp/SMS messages. It records **purpose-based consent**: for each person, for each purpose, it keeps an
append-only history of consent grants and withdrawals, and derives their current consent state from the
latest entry. Two purposes exist: **marketing communication** and **treatment communication** (appointment
/ billing reminders), tracked separately so a person can stop marketing while still getting appointment
reminders. Sensitive personal data (names, phone numbers, clinical notes, diagnoses, prescriptions, lab
results) is **encrypted at rest**, and reads of clinical records are logged. **What the software cannot do
is be a complete DPDP compliance program by itself** — the legal artefacts (notice text, a grievance
officer, a breach process, a rights-handling process) are not something code produces. That is what we need
you for.

There are **three distinct rulings** below. A4 and A5 gate today's launch; A6 is dormant until an
AI feature is switched on.

---

## A4 — Is our consent program DPDP-complete? (the general review)

**What the system does today:**
- Consent is recorded per `(person, purpose)` as an append-only history; withdrawal is a **new record**,
  never an overwrite, so the evidence of a past lawful send survives.
- Each record tags **how** consent was captured (reception verbal / digital form / WhatsApp opt-in /
  migrated-from-legacy), **who** captured it (staff member), and a **`noticeVersion`** — a *tag* recording
  *which* notice text was in effect. **The system records which notice was shown; it does not store or
  manage the notice text itself.**
- Consent is held at the **organisation (clinic business) level**, treating the clinic as the data
  fiduciary — not per branch.
- Withdrawal is **staff-mediated**: a staff member can withdraw on a person's behalf through the same path
  they grant. There is **no patient-facing self-service** portal, and **no automated data-principal-rights
  (access / correction / erasure) request handling** yet.

**What we need you to rule on / provide:**
1. **Notice text** — the actual DPDP-compliant consent notice wording (and we tag its version in the record).
2. **Grievance officer** — designate one; confirm how their contact must be surfaced.
3. **Breach-notification process** — a signed runbook for detecting and reporting a personal-data breach.
4. **Data-principal rights** — a defined process for access / correction / erasure requests (even if
   handled operationally/manually in v1, it must be a defined, documented process).
5. **Registration** — confirm whether any registration/filing is required and, if so, that it is done.
6. Confirm **organisation-level** (not per-branch) consent is the correct fiduciary boundary.

**Blocked until you respond:** the clinic **cannot rely on this system as its DPDP compliance evidence**
for messaging real patients until the notice text, grievance officer, breach runbook, and rights process
exist. Sending is technically possible; being *compliant* is not, until this lands.

---

## A5 — Explicit sign-off on the consent-*migration* reasoning (called out on purpose)

This is **separate from A4** and we are asking for it explicitly because it involves two judgment calls
that are ours-by-default and should be yours-by-decision. Please do not fold it into "the general nod" —
we want a specific written answer on both points.

**Point (i) — "no record = permission to send" (opt-out-preserving, not strict opt-in).**
The gate is: **we may contact a person for a purpose *unless* their latest record for that purpose is a
withdrawal.** In other words, **the absence of any consent record is treated as permission to send.** This
is not strict opt-in (which would be "never send without an affirmative grant on file"). We chose this
because we do not yet capture consent at every point a patient/lead is created, and strict opt-in today
would silently block *all* communication to every existing person.
- **Question:** For a v1 pilot, is treating absence-of-record as permission acceptable under DPDP, or must
  we move to strict opt-in (no send without an affirmative grant) — possibly with a re-consent sweep?

**Point (ii) — previously fully-blocked people will start getting treatment reminders again.**
The old system had a single blunt "do not contact" switch. When we upgraded to purpose-based consent, we
**migrated every "do not contact" person to a withdrawal of *marketing* only** (recorded as
migrated-from-legacy, for both patients and leads), then removed the old switch. The consequence, stated
plainly: **a person who was previously blocked from *all* messages will now still have marketing
suppressed, but will again receive treatment/appointment reminders.** We believe this is correct — the old
switch over-blocked, and appointment reminders are a distinct, transactional purpose — but the change means
someone who once said "stop contacting me" may receive a reminder.
- **Question:** Is it lawful and acceptable to **resume treatment/appointment reminders** for these
  migrated people, or must their old blanket block be preserved across *both* purposes (or a re-consent
  obtained before any treatment reminder)?

**What we need back:** a written sign-off that says, for **(i)** and **(ii)** each, either "acceptable for
v1 as described" **or** "not acceptable — do X instead" (e.g. strict opt-in, or preserve the full block, or
run a re-consent sweep).

**Blocked until you respond:** we should not send the **first treatment reminder to a migrated
previously-blocked person** until you have ruled on (ii); and the whole opt-out-preserving posture in (i)
underpins every automated send.

---

## A6 — AI data-processing agreement *(dormant — not gating today's launch)*

**Status:** the AI features (note summarisation, coding assist, no-show scoring, etc.) are **not built**.
Nothing sends any patient data to an AI/model provider today. We are flagging this **now** so it is not
lost the moment AI is switched on.

**The rule:** the moment an AI feature that processes patient data (PHI) is activated, **no patient data
may be sent to a model provider without a signed data-processing agreement** with that provider.

**What we'll need from you (when AI is picked up, not now):** a **signed DPA** with the model provider,
in place **before the first patient-data-bearing request** is sent, consistent with the DPDP posture you
set in A4/A5 (purpose limitation, consent scope).

**Blocked until then:** nothing today — this is dormant. It becomes a hard gate only when AI-on-patient-data
is enabled. Keeping it visible so the future team doesn't ship AI first and paper the DPA later.

---

## What we need back from you (summary deliverable that closes A4 + A5)

- **A4:** legal-reviewed notice text (with a version tag we record) · designated grievance officer ·
  signed breach-notification runbook · defined data-principal-rights process · registration confirmation ·
  confirmation of org-level consent.
- **A5:** written ruling on **(i)** absence-of-record-as-permission and **(ii)** resuming treatment
  reminders for migrated previously-blocked people — accept as-is, or direct a specific change.
- **A6:** noted as dormant; a signed provider DPA before any AI-on-PHI feature goes live.

---

## Important scoping note — do **not** conflate two "consents"

DPDP **data-processing consent** (this review — *may we send this person our messages?*) is **completely
separate** from the **ABDM Consent Manager** (a national health-record-sharing consent artefact governing
data exchange over the ABDM network). ABDM Consent Manager is **not built and out of scope** here. The
shared word "consent" is the only thing they have in common.

---

## Source references

- Blocker entries: [`../PRE_LAUNCH_BLOCKERS.md` → A4, A5, A6](../PRE_LAUNCH_BLOCKERS.md)
- Consent model, opt-out-preserving gate, migration behaviour, legal-review flag:
  [`ADR-0019`](../architecture/adr/0019-consent-management-dpdp.md)
- Original opt-out placeholder that was migrated: [`ADR-0018 §3`](../architecture/adr/0018-communication-sms-whatsapp.md)
- Encryption of PII/PHI at rest (the technical safeguard whose legal adequacy A4 also assesses):
  [`ADR-0020`](../architecture/adr/0020-pii-phi-field-encryption.md), [`ADR-0021`](../architecture/adr/0021-audit-event-pii-minimization.md)
- AI-on-events architecture + DPA requirement: [`ADR-0010`](../architecture/adr/0010-ai-event-consumer.md)
