# ADR-0014: Slot-Booking Concurrency Control

## Status
Accepted

## Context
The Scheduling slice must guarantee a hard invariant: **a slot cannot be booked twice**, even when
multiple staff hit the same OPEN slot at the same instant. This is a concurrency-correctness problem,
and the spine's standing rule (ADR-0006, which retired BullMQ/Redis on the event path) applies: **don't
add infrastructure for a problem Postgres already solves.**

The domain model (this slice) is a single `AppointmentSlot` aggregate with a `state` field
(`OPEN → BOOKED`). Booking is therefore a **state transition on an existing row**, not the insertion of
a new one — which matters for weighing the options below.

## Decision
**Book via an optimistic, versioned compare-and-set on the slot row — no lock acquired, no new
dependency.** Concretely:

1. Load the slot (RLS-scoped; a cross-tenant id simply isn't found → 404).
2. `slot.book(...)` — the domain method enforces `state == OPEN` and flips it to `BOOKED`.
3. `saveAndFlush` issues `UPDATE appointment_slot SET state='BOOKED', … , version = version+1
   WHERE id = ? AND version = ?`. The **`@Version`** column is the guard: the loser's update matches
   **0 rows** → `OptimisticLockingFailureException` → mapped to a clean **409**.
4. On success, `AppointmentBooked` is published through the existing Modulith event registry (ADR-0006)
   into the proven audit rail.

Additionally, a **`UNIQUE (tenant_id, provider_user_id, start_at)`** constraint makes a duplicate
*availability* slot impossible at creation time. Correctness comes from **the database rejecting the
second writer** — option (a)'s philosophy — realized as a versioned CAS because the booking is a
transition on an existing row (so a literal unique-on-insert can't guard it), and without option (b)'s
pessimistic waiting.

## Alternatives Considered

**(a) Unique constraint on `(provider_id, slot_start)` + catch the violation as 409.**
Adopted *for what it's genuinely good at* — preventing duplicate availability slots at creation — but it
**cannot guard the booking race in this model**: booking updates an existing slot row, and a unique
constraint only rejects duplicate *inserts*. To make the unique constraint the booking guard we'd have
to model booking as inserting a separate `appointment(slot_id UNIQUE)` row and *derive* slot state from
the presence of that child row. That's a legitimate design, but it splits the single stateful aggregate
the domain calls for and complicates reads. We keep the unique constraint for creation integrity and use
versioned CAS for the transition — same "DB rejects the second writer" guarantee, simpler model.

**(b) `SELECT … FOR UPDATE` pessimistic row lock.**
Correct, and also needs no new dependency. Rejected as the primary because it is heavier than required:
the loser **waits** on the winner's transaction (holding a row lock for its duration) before discovering
the slot is taken, and it requires a separate locking read before the write. The optimistic version
reaches the same correctness with **no explicit lock and a fast-fail loser**. Pessimistic locking earns
its keep under sustained high contention on one row with long transactions; our booking transactions are
short and same-slot contention is the exception, so optimistic wins. (At the engine level the versioned
UPDATE still momentarily waits on the row lock if the winner is mid-commit — but we neither hold an
application-level lock nor issue a separate `FOR UPDATE` read.)

**(c) Redis distributed lock (Redisson `RLock`).**
Rejected — the same call ADR-0006 made about Redis on the event path. A distributed lock adds an
availability dependency and a fresh class of failure modes (lock-service outage, lease expiry, clock
skew, split-brain) to guard a **single-row** transition the database already serializes correctly for
free. This is the direct analogue of retiring BullMQ in favour of the Modulith registry: no new infra
for a problem the primary datastore handles natively.

## Consequences

**Benefits:**
- Correctness is a **database property** (versioned CAS) — proven, not asserted, by a real concurrent
  test (`SlotBookingConcurrencyTest`, a genuine thread pool firing at one slot → exactly one 201).
- **No new infrastructure** — no Redis, no lock service; rides Postgres + JPA already in the stack.
- Losers **fail fast** with a clean 409 rather than waiting on a lock.
- The unique constraint independently prevents duplicate availability slots.

**Tradeoffs / debt we accept:**
- The loser gets a **409 and must react** (re-fetch availability / pick another slot). Fine for
  user-driven booking; the UI refreshes. There is no automatic retry (a retry would just re-lose).
- Under pathological same-slot contention (e.g., a flash release of a scarce slot), many callers get
  409. Acceptable for v1 — the right answer there is a **waitlist**, which is deferred.
- Requires discipline: `@Version` on the entity and `saveAndFlush` in the service so the conflict
  surfaces *inside* the transaction and maps to 409 (rather than blowing up at commit). Covered by the
  concurrency test.

## Revisit When
- Booking becomes a **multi-row transaction** (slot + linked resource/room/equipment allocation) where
  per-row optimistic locking isn't sufficient — consider consistent lock ordering or `SERIALIZABLE`.
- Same-slot contention becomes a genuine **hotspot** (high-demand slot drops) — introduce a **waitlist**
  (deferred) and/or `FOR UPDATE … SKIP LOCKED` queueing, rather than letting callers storm one row.
- We move to **self-service** booking at scale, changing the contention profile from a few staff to many
  patients on popular providers.
