# ADR-0022 — Production KMS-backed KeyProvider (envelope encryption + rotation)

**Status:** Accepted
**Date:** 2026-07-19
**Related:** [0020](0020-pii-phi-field-encryption.md) (the `KeyProvider` seam + `enc:<keyId>:` envelope format this implements against), [0018](0018-communication-sms-whatsapp.md)/[0012](0012-authentication-jwt.md) (the config-gated provider seam pattern), [0006](0006-transactional-outbox-eventing.md) (external-service TCP test mode reused). Closes the "real KMS binding" residual of **B3** in [`../../PRE_LAUNCH_BLOCKERS.md`](../../PRE_LAUNCH_BLOCKERS.md).

## Context

ADR-0020 built field encryption behind a `KeyProvider` seam but shipped only `LocalDevKeyProvider` — a
**non-production** provider that derives keys from a config secret. B3's residual is a real KMS binding
where the key-encryption key (KEK) lives in a hardware/managed key service and never enters the app.

**Environment ceiling, stated honestly.** This build environment has **no network/cloud egress**, so a
live call to AWS/GCP KMS cannot be exercised here — and we will not fake one. The integration is therefore
built and proven against **HashiCorp Vault's transit engine** run in a **local container** (offline), which
does real envelope encryption (KEK stays in Vault; the app gets a wrapped data key). The cloud-provider
binding (AWS KMS `GenerateDataKey`/`Decrypt`, GCP KMS equivalents) is the **same interface with different
credentials and one client class** — what remains is a deploy-time validation in a real cloud environment,
not new design. §"What is proven vs. what remains" below draws that line explicitly.

## Decision

### 1. Envelope encryption, done properly — and **cache the unwrapped DEK in memory** (not per-call KMS)
The KEK lives in Vault (a `transit` key) and **never leaves it**. The app obtains a **data key (DEK)** via
Vault's `datakey` endpoint, which returns the DEK **both** wrapped (ciphertext, under the KEK) **and**
plaintext (for immediate use). We persist only the **wrapped** DEK (opaque without the KEK); we cache the
**plaintext** DEK in process memory.

**The real decision (picked, not defaulted): cache the DEK; do not call the KMS per field-encrypt.**
- Our access pattern is **many small field-encrypts per request** — a patient write encrypts 2 fields + a
  blind index, an encounter write 3, an invoice 1. Routing every field-encrypt through the KMS
  (`transit/encrypt` per field) would put a network round-trip on each, multiply KMS call volume by fields
  × writes, and — worst — **put the KMS on the critical write path**, so a KMS blip blocks all clinical
  writes. That does not scale for a busy clinic.
- So: the app calls Vault only to **unwrap the DEK at startup** and to **wrap a new DEK on rotation**.
  Field encrypt/decrypt then run **locally** with the cached DEK. Fast; KMS off the hot path.
- **⚠ Accepted tradeoff, flagged (Step 7):** a plaintext DEK now lives in **process heap** for the app's
  lifetime. A heap dump / memory-scraping attacker with *also* DB access could decrypt fields. We accept
  this because (a) the per-field-KMS alternative is unviable at this access pattern, (b) the **KEK still
  never leaves Vault**, so a stolen backup/DB remains safe (the wrapped DEK is opaque; the attacker needs
  the running process's memory **and** the DB), and (c) this is the standard envelope-encryption posture.
  **Revisit trigger:** a threat model that forbids key material in app memory → move the most sensitive
  fields to per-call KMS (accepting latency) or an HSM/enclave. (The DEK is cached for the process
  lifetime; a shorter TTL re-unwrap is a possible future hardening.)

### 2. Maps onto ADR-0020's `enc:<keyId>:<base64>` format — keyId = DEK version
The `keyId` now identifies **which DEK version** encrypted the value (`enc:kms-1:…`, `enc:kms-2:…`). Each
provider only knows its own keyIds. Existing ciphertext stays decryptable **within a provider** because
every DEK version's wrapped key is persisted and unwrapped at startup (§Rotation).

**Backward compatibility — dev and KMS are deliberately SEPARATE key domains.** A value written by
`LocalDevKeyProvider` (`enc:localv1:…`) is **not** decryptable by the Vault provider, and vice versa — by
design: the committed dev key must never be able to decrypt production data, and prod must not depend on
the dev secret. A provider that meets an unknown keyId fails loudly rather than guessing. Moving data
between domains (dev→prod) is a deliberate **re-encryption pass** (§Rotation), which must also **recompute
blind indexes** (their key differs per domain, §5). This is stated as intended, not an accident.

### 3. Blind-index key — a separate, **stable** key (dedupe depends on it)
The blind index (ADR-0020 §4) must be deterministic and **stable** — if its key changed, every existing
`phone_bidx` would stop matching and dedupe would silently break. So under the KMS provider the blind-index
HMAC key is a **dedicated DEK generated once, wrapped by the KEK, persisted, unwrapped at startup, and
cached — and NOT rotated with the field DEK.** Rotating it is a separate operation requiring a full
blind-index recompute (deferred, flagged).

### 4. Key rotation — the mechanism is now real, not just claimed
`rotate()` generates a **new** DEK via the KMS (new keyId), persists its wrapped form, marks it current,
and caches it. New writes use the new keyId; **old ciphertext under the old keyId still decrypts** because
the old DEK remains cached (and is re-unwrapped from its persisted wrapped form on restart). This makes
ADR-0020's "keyId lets old and new coexist" claim a **tested fact** (Step 4 test: encrypt under v1, rotate
to v2, both decrypt — including across a simulated restart).
- **Old ciphertext migration is lazy and inherent:** the converter always writes with the *current* key,
  so any row updated after a rotation is transparently re-encrypted under the new DEK. Not-yet-touched rows
  keep decrypting under their old keyId.
- **Deferred:** an explicit **bulk re-encryption** sweep (force every row to the current key in one pass —
  the PiiBackfill pattern re-pointed) and **automated rotation scheduling**. The rotation *mechanism* is
  built and proven; the *automation* is not.

### 5. Provider selection & credentials
`clinova.crypto.provider` (default `local`) selects the provider: `local` → `LocalDevKeyProvider`
(unchanged default for dev/CI, so the suite is never blocked on an external service); `vault` →
`VaultKeyProvider`. Vault address/token come from **config/env only, never committed** (`token` is an env
reference). The wrapped DEKs live in a small non-tenant table `field_encryption_key` — safe to store, since
they are opaque without the KEK.

## Alternatives considered
- **Per-field KMS calls (`transit/encrypt` per value)** — rejected for our access pattern (latency, call
  volume, KMS on the critical path). Envelope + DEK cache is the standard answer.
- **A DEK regenerated per startup (no persistence)** — rejected: old ciphertext would become undecryptable
  after a restart. The wrapped DEK must be persisted.
- **Spring Vault / a Vault Java driver dependency** — rejected as unnecessary weight; the transit API is a
  handful of JSON calls over the `RestClient` we already have. Keeps the binding thin and portable.
- **A cloud KMS binding built here** — impossible to *prove* offline; built the real integration against
  Vault instead and left the cloud client as the documented swap.

## What is proven vs. what remains a deploy-time cloud binding
- **Proven here, against a real external key service (local Vault transit, offline):** envelope
  encryption (KEK never leaves Vault; app persists only the wrapped DEK); DEK unwrap-at-startup and cache;
  local AES-256-GCM field crypto under the KMS-issued DEK; stable blind index; **rotation with old+new
  keyId coexistence, including across a simulated restart**; the default dev path untouched.
- **Remains for deployment (honest ceiling):** the specific **cloud-provider client** (AWS KMS / GCP KMS)
  — a parallel `KeyProvider` calling `GenerateDataKey`/`Decrypt` instead of Vault's `datakey`/`decrypt`,
  same interface, same `WrappedKeyStore`, credentials from the cloud IAM role — must be **validated in a
  real cloud environment at deploy time** (no egress here). And: automated rotation scheduling + the bulk
  re-encryption sweep (§4), TDE at the infra layer, and the `event_publication` serialization guard
  (ADR-0021) remain their own open items — this ADR does not close them.

## Consequences
- **Positive:** production-grade key custody (KEK in a key service, not in app config); rotation is real
  and tested; dev/CI unaffected; the cloud binding is a small, well-scoped swap.
- **Negative / accepted:** a DEK in process memory (§1, flagged); Vault (or the cloud KMS) is now a
  **startup** dependency for the prod provider (a KMS outage blocks *startup/rotation*, not steady-state
  field crypto — a deliberate improvement over KMS-on-every-write); dev↔prod are incompatible key domains
  (migration = re-encrypt + recompute blind indexes).

## Revisit when
A cloud KMS is wired and validated in a real environment (retire this Vault-proven note for that provider) ·
a threat model forbids key material in app memory (per-call KMS / HSM) · automated rotation or a bulk
re-encryption sweep is scheduled · the blind-index key must rotate (full recompute).
