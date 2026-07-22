# ADR-0020 — Application-level field encryption for PII/PHI at rest (+ audit-on-read)

**Status:** Accepted
**Date:** 2026-07-19
**Related:** [0004](0004-postgresql-datastore.md) (Postgres/at-rest), [0005](0005-multitenancy-rls.md) (RLS — the *other* layer), [0006](0006-transactional-outbox-eventing.md) (audit rail reused for read-audit), [0012](0012-authentication-jwt.md)/[0018](0018-communication-sms-whatsapp.md) (the config-seam pattern reused for the KMS), [0015](0015-lead-aggregate-and-conversion.md) (phone-match dedupe we must not break), [0016](0016-encounter-to-billing-trigger.md) (Encounter clinical free-text), [0017](0017-gst-tax-invoicing.md) (invoice recipient). Closes **B3** in [`../../PRE_LAUNCH_BLOCKERS.md`](../../PRE_LAUNCH_BLOCKERS.md).

## Context

Directly-identifying PII/PHI is stored **in plaintext** today — phone numbers, names, and the
highest-sensitivity data on the platform: Encounter clinical free-text (notes, diagnosis, prescription).
`PRE_LAUNCH_BLOCKERS.md` B3 flags this.

**This is a different threat model from RLS, and the two must not be conflated.**
- **RLS (ADR-0005)** stops one tenant's *application role* from reading another tenant's rows. Its own
  threat model already **assumes the `clinova_app` credential could be compromised** — RLS is what keeps
  a compromised app-role from ranging across tenants.
- **Field encryption** defends against a different attacker: **anyone who can read the raw table** — a
  DBA running `SELECT *`, a stolen backup file, a misconfigured replica, a compromised DB credential.
  RLS does nothing against these; they read the bytes directly. Encryption means those bytes are
  ciphertext they can't decrypt without a key that **does not live in the database**.

They are **complementary, not redundant.** RLS = tenant isolation via the app path; field encryption =
confidentiality against whoever holds the raw bytes. Neither substitutes for the other.

## Decision

### 1. Mechanism — **(c) both**, with application-level field encryption as the part we build
- **Built now: application-level field encryption** (option (a)) — a JPA `AttributeConverter` using
  **AES-256-GCM** on specific columns. Ciphertext at rest; plaintext only in application memory. Per-field
  control, works on any infra (managed cloud or self-hosted), and — decisively — it defends against the
  **compromised-DB-credential / DBA / backup** threat, which is the realistic one and the one RLS's model
  already treats as in-scope. This is the layer that actually matters.
- **Mandated as infra baseline: TDE / volume encryption** (option (b)) — cheap or free with managed
  Postgres and cloud disks. It defends physical/backup-media theft but **not** a compromised credential or
  an admin's arbitrary `SELECT`, so on its own it does not close B3. We require it operationally (a
  deployment checklist item, not code) *in addition to* (a).
- **Rejected: (b) alone** — the common "just turn on disk encryption" answer. It leaves every realistic
  software-level attacker (compromised credential, insider `SELECT`, logical backup) reading plaintext.

AES-**GCM** with a random 12-byte IV per value → **non-deterministic** ciphertext: the same phone encrypts
to different bytes each time, so ciphertext does **not** leak which rows share a value (that property is
why we need the blind index below, §4). Stored format: `enc:<keyId>:<base64(iv‖ciphertext‖tag)>` — the
`keyId` prefix is what makes key rotation possible without a single-pass re-encrypt (§2).

### 2. Key management — externalized, envelope-shaped, KMS behind a config seam
A field-encryption key sitting in `application.yml` or the DB defeats the entire point (whoever reads the
backup likely reads the config too). So:
- **Rejected outright: a static key in `application.yml`.** Same blast radius as no encryption against the
  backup/DBA threat. Stated so no one "simplifies" to it.
- **Chosen: the key is externalized behind a `KeyProvider` seam** — a KMS (cloud KMS or self-hosted Vault)
  referenced by env/secret-manager config, **never committed**. Same seam pattern as `MessageProvider`
  (ADR-0018) and the JWT decoder (ADR-0012): a **local/dev** implementation clearly marked
  **non-production**, and a real KMS binding behind a profile/config flag.
- **Envelope-shaped for rotation:** the design is envelope encryption — a **KEK in the KMS wraps a data
  key (DEK)**; the app unwraps the DEK at startup and holds it in memory only. Because every ciphertext
  carries its `keyId`, a new key version can be introduced as *current* while old rows still decrypt under
  their old key — **rotation without re-encrypting every row in one pass**. (Rotation *execution* — the
  background re-encrypt sweep — is deferred; see §Deferred.)
- **Dev/CI key is deterministic, and that is deliberate** (unlike the ephemeral JWT key of ADR-0012): the
  `LocalDevKeyProvider` derives keys from a configured master secret, so **encrypted data survives a
  restart**. An ephemeral field key would mean losing all data on every restart. It logs a loud
  non-production warning when the built-in dev secret is in use.

### 3. Field-level scope — deliberate, PII/PHI only (not operational data)
Encrypted (directly-identifying PII/PHI):

| Module | Column(s) | Why |
|--------|-----------|-----|
| Patient | `full_name`, `phone` (+ `phone_bidx`, §4) | name + number are directly identifying |
| Lead | `contact_name`, `contact_phone`, `contact_email` | same |
| Encounter | `clinical_notes`, `diagnosis_code`, `prescription` | **highest-sensitivity, least-structured — scoped in explicitly so free-text doesn't slip through** |
| Billing (Invoice) | `recipient_name` | patient name snapshot on the invoice |

**Deliberately NOT encrypted** (operational / non-identifying / would break semantics): tenant/facility/
patient **UUIDs** (opaque, needed for joins/RLS), Lead/Encounter/Invoice **status enums**, money **paise**
amounts, `mrn` (internal generated code), Encounter **numeric vitals** (height/weight/BP/temp — numeric
columns, not free-text identifiers; encrypting would force a type change and lose numeric semantics),
`gender`, `date_of_birth` (a **quasi-identifier**, and a `DATE` column — left operational; a conscious
call, revisitable), invoice **supplier GSTIN/legal-name/address** (the clinic's *own public* tax identity,
not patient PII), HSN/SAC, dates. **ABHA** has no column yet (Patient is thin, ADR-0001/0015); when it is
added it MUST use the converter.

### 4. Phone dedupe must not break — blind index, not deterministic encryption
`LeadConversionService` dedupes via `PatientDirectory.findPatientIdByPhone` → `WHERE phone = ?`. Against
non-deterministic ciphertext that query never matches. Two wrong ways out, both rejected:
- **Downgrade phone to deterministic encryption** so `=` works — rejected: deterministic ciphertext
  **leaks equality** (identical ciphertext reveals which patients share a number), reintroducing a
  different confidentiality weakness.
- **Silently drop dedupe** — rejected: breaks ADR-0015 behaviour.

**Chosen: a blind index.** A separate `patient.phone_bidx` column stores `HMAC-SHA256(blindKey, phone)` —
**deterministic, so equality search works**, but it reveals only *that* two rows share a number, never the
number itself, and the actual `phone` stays non-deterministically encrypted. Dedupe queries
`WHERE phone_bidx = ?`. The blind-index key is a distinct subkey from the encryption key. (Trade-off,
stated: a blind index does leak equality on the indexed field by construction — the accepted minimum to
keep exact-match dedupe; it's scoped to phone only.)

### 5. Audit-on-read for clinical data — scoped to clinical *views*, not universal read-logging
B3's other half: today only **writes** are audited. We add a read-audit for the **Encounter clinical
record view** — a new authenticated `GET` that returns the decrypted clinical detail emits
`CLINICAL_RECORD_VIEWED` on the existing audit rail (ADR-0006), answering *"who looked at this patient's
clinical record, and when."*
- **Scoped deliberately to clinical-detail views, not every read of every table.** Universal read-logging
  would generate enormous audit volume (every list, every dashboard tick, every internal `EncounterDirectory`
  lookup billing does to build a line item) for near-zero compliance value. The compliance-relevant question
  is access to the *clinical record*, so that is what we log. Internal system reads (billing reading the
  encounter summary) are **not** audited as a human view.

## Consequences
- **Positive:** PII/PHI is ciphertext at rest; a DBA/backup/compromised-credential attacker can't read it
  without the KMS key. Dedupe preserved via blind index. Clinical-record access is now attributable.
  RLS untouched — this is a second, independent layer.
- **Negative / accepted:** blind index leaks phone-equality (by design, phone only); encrypted columns are
  not range/prefix/`LIKE`-searchable (none needed today); a small crypto cost per read/write; correctness
  now depends on the KMS/key being available and **stable** (lose the key → lose the data — the reason the
  dev key is deterministic and prod uses a managed KMS).
- **Known residual exposure — FLAGGED, not silently resolved:** the **`audit_log.new_state` JSONB** and a
  few **event payloads** (e.g. `EncounterCompleted` carries `diagnosisCode`; `PatientRegistered` carries
  name/phone) still snapshot PII/PHI **in plaintext**. Field encryption covers the operational tables, not
  the audit snapshots. Minimizing/encrypting PII in audit snapshots and event payloads is a **follow-up**
  (see §Deferred) — called out here rather than left to be discovered.

## Legal note (same posture as GST/CA, DLT/WhatsApp, DPDP)
This is a concrete *technical safeguard* and supports DPDP's "reasonable security safeguards" obligation,
but it is **not** by itself a compliance determination. Whether the chosen fields, algorithm, and key
management meet the legal bar is part of the **DPDP legal-counsel review** already tracked as blocker **A4**.

## Deferred (see `SPINE.md`)
Automated **key-rotation execution** (the re-encrypt sweep; the *architecture* supports it via `keyId`,
the background job does not exist) · field encryption for **future modules** (Pharmacy/Lab/Insurance) when
built · **encrypting/minimizing PII in audit-log snapshots and event payloads** · **communication**
plaintext copies (`message_request.recipient_phone`/`rendered_content`, `lead_contact_log.note`) — same
PII class, out of this ADR's Patient/Lead/Encounter/Billing scope, tracked as follow-up · searchable
encryption beyond the phone blind index · encrypting `date_of_birth` (would need a `DATE`→`TEXT` migration).

## Revisit when
A real KMS is wired (dev provider retired) · a new equality/lookup need arises on an encrypted field
(add a blind index deliberately, don't downgrade to deterministic) · key rotation is actually exercised ·
audit-snapshot PII minimization is scheduled · ABHA or other identifiers are added to Patient.
