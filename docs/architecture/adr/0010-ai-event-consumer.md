# ADR-0010: AI as an Event-Consumer Tier with Human-in-the-Loop

## Status
Accepted

## Context
P9 settles the *policy*: AI proposes, humans dispose — no autonomous clinical or financial action.
This ADR decides the *architecture* that makes that policy structural rather than a guideline someone
can bypass under deadline. The constraints:
- AI capabilities (note summarization, ICD-10/SNOMED coding assist, no-show/risk scoring, follow-up
  nudges, lead scoring, NL analytics — §15) are **triggered by domain events** and are **not on the
  critical path** of booking, charting, or billing. A doctor must be able to sign an encounter whether
  or not the summarizer is up.
- AI must operate on **tenant-scoped, consent-permitted** data only (§8, ADR-0005), and every AI
  output needs **provenance** for audit (§14, §15).
- PHI must not leak to a model provider without a data-processing agreement.

The forcing tension: how do we add AI everywhere in the product **without** coupling core flows to
model latency/availability, and **without** giving AI a path to act on its own or to sidestep tenant/
consent enforcement?

## Decision
Implement AI as a **dedicated consumer tier over the event backbone** (ADR-0006), not as inline calls
in the request path and not (yet) as an autonomous service with its own data reach.

Every AI capability follows the same pipeline:
**event/trigger → retrieve context (tenant-scoped, consent-checked) → model call → structured proposal
→ human approval checkpoint → write-back as a first-class, audited action.**

- AI workers subscribe to events (`EncounterSigned`, `AppointmentBooked`, `LeadCaptured`, …), do their
  work **asynchronously**, and produce **proposals** (a suggested summary, suggested codes, a no-show
  score, a nudge) — never committed state changes.
- A **human checkpoint is mandatory** for anything clinical or financial: the doctor accepts/edits the
  summary and codes; the no-show score only tunes reminder intensity (it never cancels an appointment);
  nudges land in a human's queue.
- AI workers get context **only** through tenant-scoped, consent-filtered queries — the same isolation
  (ADR-0005) and purpose propagation (§8, event envelope carries `purpose`) that governs every other
  consumer. AI is not privileged with broader data access.
- Model calls go to the provider (latest Claude models, e.g. Opus 4.8) with **structured tool-use**,
  from Java (ADR-0011) — via the **official Anthropic Java SDK**, or Spring's **`RestClient`/`WebClient`**
  against the Messages API where we prefer no SDK dependency. The event-consumer *architecture* is
  unchanged by the stack switch; only the client library differs. Every output stores **prompt, model
  version, and provenance** for audit. PHI leaves only under a signed data-processing agreement.

## Alternatives Considered

**A. Inline synchronous AI calls in the request/response path.**
Rejected. Putting a model call between "doctor clicks sign" and the response couples a core clinical
action to model latency (hundreds of ms to seconds) and availability — a provider hiccup would block
charting or booking. It also invites accidental autonomy (the AI result flowing straight into a
committed write to "save a click"). The event-consumer approach keeps AI entirely off the critical
path and makes the human checkpoint the only route to a state change.

**B. A standalone AI microservice with its own direct data access.**
Rejected *for now* (premature service split, ADR-0002). Giving AI its own service and its own database
reach duplicates the tenant-isolation and consent-enforcement logic (ADR-0005, §8) in a second place —
precisely the enforcement we most need to be singular and auditable. It also fragments provenance/audit.
As an event consumer inside the modular monolith, AI reuses the existing isolation and audit machinery;
we can extract it to a service later along its event seam if scale demands, without re-solving
consent/tenancy.

**C. Autonomous/agentic AI that takes actions directly (auto-code, auto-cancel no-shows, auto-send).**
Rejected — it violates P9 and, in a clinical/financial context, is a liability and trust non-starter
for the buyer. Automating the *approval* away is exactly the line we don't cross; automating the
*preparation* (draft, suggestion, score) is the whole value. The human checkpoint is a feature, not a
limitation.

## Consequences

**Benefits:**
- Core flows are immune to AI latency/outages — AI is additive, never blocking.
- P9 is enforced by architecture: with proposals-only + mandatory human checkpoint, there is no code
  path for AI to act autonomously.
- AI reuses one implementation of tenant isolation, consent, and audit (no second enforcement surface
  to keep correct).
- New AI capabilities are new consumers of existing events — additive, like any other consumer.

**Tradeoffs / debt we accept:**
- AI outputs are **asynchronous/eventually available** — a summary or score appears shortly *after* the
  triggering action, not instantly. The UX must present AI outputs as arriving/proposed, not as
  synchronous results.
- Every consumer must pass and honor tenant + consent + purpose context; a bug there is a compliance
  issue, so it needs the same test rigor as other consumers (§18).
- Provenance/versioning storage for every AI output (prompt, model version, provider) is required
  overhead — but it's also the audit asset.
- External provider dependency (latency, cost, data-processing agreement, model deprecation) — mitigated
  by the ACL/adapter pattern so the provider is swappable.

## Revisit When
- A capability genuinely needs **synchronous, low-latency inline AI** (e.g., real-time coding
  autocomplete as the doctor types) — introduce a bounded, tightly-SLA'd synchronous path for *that*
  capability, still ending in a human checkpoint, without moving the async majority.
- **OR** AI load/scaling or independent deploy cadence justifies extracting the AI tier to its own
  service along its event seam (ADR-0002 trigger).
- **OR** regulation or buyer trust evolves to permit *bounded* autonomous actions in specific low-risk
  areas — reconsider the human-checkpoint scope deliberately (and only within what P9 allows).
