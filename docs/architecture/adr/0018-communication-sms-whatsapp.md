# ADR-0018 — Communication: real SMS/WhatsApp, provider abstraction, consent & compliance

**Status:** Accepted
**Date:** 2026-07-18
**Supersedes / Superseded by:** —
**Related:** [0005](0005-multitenancy-rls.md) (RLS + async tenant binding), [0006](0006-transactional-outbox-eventing.md) (event/audit rail), [0012](0012-authentication-jwt.md) (issuer decoupling pattern reused here), [0014](0014-slot-booking-concurrency.md) (DB-rejects-the-second-writer idempotency), [0015](0015-lead-aggregate-and-conversion.md) (Lead aggregate + contact log we reuse), [0016](0016-encounter-to-billing-trigger.md)/[0017](0017-gst-tax-invoicing.md) (the "compliance is a pre-launch blocker, flag don't imply certainty" posture we repeat)

## Context

The Revenue Loop (ADR-0001) is *Lead → Appointment → Visit → Bill → **Follow-up***. Everything up to Bill exists. Follow-up has been *recorded* (the append-only `lead_contact_log`, ADR-0015 Step 4) but never **sent** — no message has ever left the system. This ADR builds the first real outbound channel, driven two ways:

1. **Manual** — front-desk/growth follows up on a Lead (a person clicks "send").
2. **Automated** — appointment reminders fire ahead of a booked Scheduling slot with no human in the loop (our **first time-based trigger**).

Three forces shape the decision, and two of them are *not* code:

- **The provider is swappable and unbuilt.** We will not hard-wire MSG91/Gupshup/Meta into domain services, and we cannot build a real integration yet (see the blocker below). We need a seam, a zero-external-call default, and env-only credentials.
- **India gates the channel before code does.** SMS sender IDs and *every template* must be registered on TRAI **DLT** before a single SMS can be delivered; WhatsApp Business API requires Meta-approved templates for business-initiated messages. This is an operational, real-world gate independent of whether our code is correct.
- **DPDP consent is real but the module isn't.** We must not message someone who has opted out, but a full Consent Management context is out of v1 scope. We need a minimal, honest gate — not a fig leaf that *implies* full DPDP compliance.

## Decision

### 1. Provider abstraction — a decoupled seam, logging stub by default (reuse the ADR-0012 pattern)

A `MessageProvider` interface (`SendOutcome send(OutboundMessage)`) is the only thing domain services know about. The default bean is **`LoggingMessageProvider`** — it logs and returns success, making **zero external calls**, registered `@ConditionalOnMissingBean(MessageProvider.class)`. A real provider (MSG91/Gupshup for SMS+WhatsApp) is introduced later as a `@ConditionalOnProperty`-gated bean reading credentials **from the environment, never committed**; because it supersedes a `@ConditionalOnMissingBean` default, **swapping the provider is a config/profile change, not a code change in any caller** — exactly how ADR-0012 decoupled JWT *issuance* from *verification* so SSO becomes a config swap. Callers depend on the interface; the wiring is an infrastructure detail.

We deliberately **do not commit a stubbed HTTP client**. There is nothing to integrate against until DLT/WhatsApp registration exists (below), and a fake client would imply a readiness we don't have. The interface + logging default *is* the honest state.

### 2. **Pre-launch blocker (operational, not code)** — DLT + WhatsApp registration

Recorded with the same posture as GST (ADR-0016/0017): **stated plainly, not buried in a backlog.** Before *any* real message is delivered in production, independent of code readiness:

- **TRAI DLT** registration of the sender/header **and every content template** (SMS). Unregistered templates are rejected/blocked by operators.
- **Meta WhatsApp Business** template approval for business-initiated messages; session vs. template-message rules.
- Consent/scrubbing and the **promotional send-window** rules (see §5).

The code being correct does **not** make sending legal or deliverable. This is a hard gate owned by ops/compliance, tracked in `SPINE.md` as a blocker exactly like "CA sign-off before real GST invoicing."

### 3. DPDP consent v1 — a minimal opt-out gate, honestly scoped

A single `do_not_contact` boolean is added to **Lead** and **Patient** (default `false` = contactable). It is checked **before every send** (manual and automated). This is a **placeholder, not DPDP compliance** — no purpose-scoped consent, no consent artefacts, no grievance/withdrawal workflow. Full consent management is a **deferred context**; when it lands it subsumes this flag. We flag the gap rather than imply certainty. Consent read is via the owning module's public directory (`LeadDirectory`/`PatientDirectory`), so `communication` never reaches into Lead/Patient internals.

### 4. Automated reminders — **polling (`@Scheduled`), not a job scheduler** (for now)

For v1 a single-instance `@Scheduled` poller that queries "BOOKED slots starting within the reminder window" and sends once is **sufficient and far simpler** than a delayed-job/Quartz scheduler. We make the call explicitly and state the **trigger to revisit**: move to a clustered job scheduler (Quartz/db-backed queue) or a distributed lock when **any** of these is true —

- reminder volume outgrows one node processing the window each cycle (order thousands/minute), or
- we need **sub-minute** firing precision (polling granularity = poll interval), or
- we run **multiple app instances** and must stop them polling the same tenants concurrently (coordination/duplicate-work — note: correctness is *already* protected by §6 idempotency; this trigger is about *wasted work*, not double-sends).

Until then: `@Scheduled` off by default (`clinova.comm.reminder.scheduled=false`, so it never fires in tests), enabled per-environment.

### 5. Send-window (quiet-hours) guard — hold vs. reject, never silently drop

A config-driven window (`send-window.start-hour`/`end-hour`, evaluated in IST) guards every send. Behaviour is **explicit, not a silent drop**:

- **Manual send outside the window → REJECT** (`409 outside_send_window`). A human is present; tell them plainly rather than queue something they think went out.
- **Automated reminder outside the window → HOLD.** The poller creates **no** message row and simply skips that appointment this cycle; the next in-window poll sends it. Because no row is created outside the window, idempotency (§6) is untouched — the reminder is still sent exactly once, just deferred into the window.

### 6. Idempotency — the DB rejects the second writer (reuse ADR-0014's spine)

A reminder must fire **exactly once per appointment**, even under overlapping/concurrent polls. Mechanism: a **unique constraint** `message_request(tenant_id, appointment_id, reminder_type)`. The reminder path flushes the `QUEUED` insert **before** calling the provider; a concurrent second writer blocks on the unique key, then takes a `DataIntegrityViolationException` on that insert and returns **without ever calling the provider**. So under N concurrent polls we get **one row and one provider call**. This is the same "let the database reject the second writer" principle as slot booking (ADR-0014) and gap-free invoice numbering (ADR-0017) — no app-level lock, no Redis. Manual sends have `appointment_id = NULL, reminder_type = NULL`; Postgres treats NULL-bearing unique keys as distinct, so many manual messages to the same recipient are unaffected. Proven by a real concurrent test (`ReminderIdempotencyConcurrencyTest`).

### 7. Tenant binding for the system-triggered poller

The poller has **no request and no JWT**, so it cannot get a tenant from a token. It enumerates tenants from the **non-RLS `organization` table** (readable by `clinova_app` with no tenant bound) via `OrganizationDirectory.allTenantIds()`, then for each tenant **sets `TenantContext` *before* invoking the transactional reminder work**. Because the transaction opens *after* the context is set, the Hibernate multi-tenancy provider binds `app.current_tenant` correctly at session checkout (ADR-0005) — giving the **same guarantee** the `doWork(...)` trick gives async `@ApplicationModuleListener`s, but **without** needing `doWork` here: `doWork` is only required when the transaction opens *before* the body can set context (the async-listener case). The poller controls that ordering, so it doesn't. This distinction is stated so a future maintainer doesn't cargo-cult `doWork` where it isn't needed — or, worse, omit context-before-transaction where it is.

## Alternatives considered

- **Hard-wire a provider SDK into services** — rejected; couples the domain to a vendor and to credentials, and blocks the SSO-style config swap. The interface costs nothing.
- **Commit a stubbed HTTP provider now** — rejected; implies readiness we don't have (DLT unbuilt) and would rot. Interface + logging default is the honest seam.
- **Job scheduler (Quartz) from day one** — rejected as premature; polling is sufficient at v1 volume and simpler to reason about. We wrote down the exact trigger to adopt it.
- **`reminded_at` marker on the slot** instead of a unique constraint — viable, but it scatters reminder state into Scheduling and needs a conditional `UPDATE ... WHERE reminded_at IS NULL` to be race-safe. The unique constraint keeps reminder state *in* the communication module (where it belongs) and reuses the exact idempotency spine we already trust (ADR-0014/0017).
- **Silently drop out-of-window / opted-out sends** — rejected; violates "flag, don't silently resolve." We reject (manual) or hold (reminder), and we never message an opt-out.
- **A full Consent context now** — rejected as scope creep; the boolean is the honest minimum, explicitly labelled a placeholder.

## Consequences

- **Positive:** first real outbound channel; vendor- and credential-decoupled; provably idempotent reminders; consent-gated; window-guarded; system job with correct tenant isolation. The compliance gate is visible, not implied.
- **Negative / accepted:** the logging default sends nothing real (by design until DLT); polling granularity = poll interval; the opt-out flag is not DPDP; single-instance poller assumption; reminder content in code must eventually be reconciled with DLT-registered templates (the strings here are illustrative).
- **Deferred (in `SPINE.md`):** delivery-status webhooks, inbound/two-way messaging, campaigns/broadcast, template-authoring UI, email channel, full consent management, the DLT/WhatsApp registration workflow itself, and multi-instance poller coordination.

## Revisit when

A real provider is wired (DLT cleared) · reminder volume/precision/instance-count hits the §4 trigger · the Consent Management context is scheduled · we add a second reminder offset per appointment (the `reminder_type` column already anticipates this).
