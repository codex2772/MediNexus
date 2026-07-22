# ADR-0006: Transactional Outbox as the Event Backbone

## Status
Accepted

## Context
P6 makes events the backbone: analytics (ADR-0007), notifications, AI (ADR-0010), and future contexts
(pharmacy, lab) are all downstream consumers of domain events, and cross-context consistency is
eventual (ADR-0002). That creates a classic distributed-write hazard: when a command both **changes an
aggregate** (e.g., `Appointment → booked`) and **must emit an event** (`AppointmentBooked`), doing the
DB write and the message publish as two separate operations means a crash between them either loses the
event (write committed, publish failed) or emits a phantom (publish succeeded, write rolled back).
Either is corruption — a booking with no reminder, or a reminder for a booking that doesn't exist.

The constraint: guarantee that **an event is emitted if and only if its state change committed**, with
a mechanism that doesn't require a distributed transaction between Postgres and a message broker (which
we don't have and don't want the operational weight of at this stage).

> **Re-derived for the Java + Spring Boot stack (ADR-0011).** The transactional-outbox *pattern* is
> unchanged; the *mechanism* is now Spring Modulith's built-in registry instead of a hand-built outbox
> table + relay. This is a genuine simplification — see the note at the end of Decision.

## Decision
Use the **transactional outbox pattern**, implemented via **Spring Modulith's Event Publication
Registry** (ADR-0011) — a framework-native transactional outbox — rather than custom outbox machinery:
1. A command handler mutates the aggregate **and** publishes a domain event via Spring's
   `ApplicationEventPublisher` **inside the same Postgres transaction** (ADR-0004's ACID guarantee).
   Spring Modulith persists an `event_publication` row in that same transaction. Atomic by
   construction — no dual write.
2. Consumers are `@ApplicationModuleListener` methods (async, transactional, after-commit). On success
   the publication is marked **completed**; on failure or crash it remains **incomplete** and is
   **republished on restart / retry** — this is the at-least-once delivery the relay used to provide,
   now maintained by the framework.
3. Consumers are **idempotent**, deduplicating on `eventId` from the standard envelope (§11.2), so
   at-least-once is safe.
4. Events are **versioned**; schema changes are additive and validated by a schema-contract check in
   CI (§18).

Aggregates are **state-stored** (current state persisted) and *emit* events — this is not full event
sourcing (the event log is not the source of truth; the aggregate tables are).

**Delivery model, staged:**
- **v1 — in-process async module listeners.** Consumers run as `@ApplicationModuleListener`s inside the
  monolith deployable; durability and at-least-once come from the Event Publication Registry, not from a
  message broker. No Redis queue, no Kafka, no separate worker processes in v1.
- **Later — externalize to a broker** when throughput, retention, replay, or cross-service delivery
  demands it: **Spring Modulith event externalization** publishes registered events to **Kafka or
  RabbitMQ via Spring Cloud Stream**. Only then do consumers become separate worker processes. The
  domain and the registry are transport-agnostic — externalization is a configuration/adapter change,
  not a redesign.

> **§4.2 inconsistency — now resolved (was flagged pending sign-off under the Node stack).** The earlier
> conflict (a literally in-process bus can't feed *separate* worker processes) is resolved by the stack
> change: in **v1**, consumers are **in-process** async module listeners in the single monolith
> deployable (durability via the registry, not a queue). **Separate worker processes appear only after
> broker externalization.** README §4.2 has been updated to match (event box → "Spring Modulith event
> publication registry"; Redis no longer carries the event queue; the async consumers are labelled
> in-process-in-v1). The prior Redis/BullMQ resolution is dropped — Modulith supersedes it.

**What this replaces:** the Node-era design specified a custom `outbox_event` table plus a hand-written
relay (a `SELECT … FOR UPDATE SKIP LOCKED` poller) and a Redis/BullMQ queue. Spring Modulith's registry
provides the atomic publish, incomplete-publication tracking, and republication natively — so we delete
that custom infrastructure. **Net: one fewer subsystem to build, test, and operate, and Redis leaves the
event path entirely** (it remains only for cache / rate-limit / optional locks — ADR-0005).

## Alternatives Considered

**A. Direct dual-write (write to DB, then publish to the broker in the handler).**
Rejected. This is the exact hazard described in Context: no atomicity between the two systems, so a
crash or broker outage between them silently loses or duplicates events. In a system where events
drive reminders, bills, and clinical follow-ups, that is unacceptable corruption. The outbox exists
specifically to eliminate this failure mode.

**B. Hand-built outbox table + custom skip-locked poller (the Node-era design, ported to the JVM).**
Rejected. A custom `outbox_event` table drained by a `SELECT … FOR UPDATE SKIP LOCKED` relay is the
*correct* pattern when the framework gives you nothing — and it is exactly what we'd have built on Node.
On Spring Modulith it duplicates the Event Publication Registry, which already does the atomic publish,
incomplete-tracking, and republication. Rebuilding that ourselves is machinery to write, test, tune
(polling interval, batching, dead-lettering), and operate for no capability the registry lacks at our
scale. We adopt the framework mechanism and keep skip-locked polling in mind only if we later hit a
registry limitation.

**C. Kafka (or a full event-streaming platform) as the backbone from day one, via Spring Cloud Stream.**
Rejected as premature — though it's the likely *destination*. At pre-PMF, single-region, modular-
monolith scale, Kafka adds a heavyweight distributed system (brokers, partitions, consumer-group
management, ops expertise) to solve throughput and retention problems we don't have yet. The registry
gives us at-least-once/idempotent semantics in-process now, and Spring Modulith **event externalization**
makes the move to Kafka/RabbitMQ a configuration step (not a rewrite) when replay, high fan-out, or
retention demands appear.

**D. Full event sourcing (event log as the source of truth).**
Rejected. It offers a perfect audit trail and temporal queries, but imposes large complexity —
projections for every read, event-schema evolution as a first-class discipline, and a steep team
learning curve — on contexts that are mostly CRUD-with-notifications. Most of our aggregates don't
need reconstruction-from-events. We get the audit trail we actually require from the append-only audit
log (§14) and the outbox stream, without paying full-ES tax across every context.

## Consequences

**Benefits:**
- State change and its event are atomic — no lost or phantom events, ever, by construction.
- **The mechanism is framework-provided:** no custom outbox table, relay, or queue to build/operate;
  Spring Modulith maintains the registry, republication, and completion tracking (see ADR-0011).
- Transport-agnostic: the domain publishes events regardless of what carries them; **externalizing** to
  Kafka/RabbitMQ (Spring Cloud Stream) is a config/adapter change (supports ADR-0002's extraction story).
- At-least-once + idempotent consumers is a well-understood, debuggable delivery model.

**Tradeoffs / debt we accept:**
- **Eventual consistency** between contexts: a downstream reaction (reminder, invoice draft, projection
  update) lags the committing transaction by the listener's after-commit dispatch latency. All consumers
  and UIs must be designed for this; nothing may assume a synchronous cross-context read is immediately
  consistent.
- **Idempotency is mandatory, not optional** — every consumer must dedupe on `eventId`, and this must
  be covered by a standing test (§18 lists the outbox idempotency test as non-negotiable).
- **After-commit async listeners don't roll back the producer** — a consumer failure leaves an
  *incomplete* publication that the registry retries/republishes; we must configure retry + a
  dead-letter/alerting strategy for publications that never complete.
- The `event_publication` registry table accumulates completed rows and needs periodic purging (Spring
  Modulith provides a completed-publications cleanup).

## Revisit When
- Event throughput, fan-out to many consumers, **or replay/retention needs** (e.g., rebuilding a new
  read model or onboarding a new consumer from history) exceed what in-process registry-backed delivery
  serves comfortably → **externalize** events to Kafka/RabbitMQ via Spring Modulith + Spring Cloud
  Stream (consumers then become separate worker processes).
- **OR** a context is extracted to its own service (ADR-0002 trigger) and needs cross-service event
  delivery with broker-backed durability.
