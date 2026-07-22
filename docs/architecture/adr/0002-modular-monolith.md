# ADR-0002: Modular Monolith with DDD Bounded Contexts

## Status
Accepted

## Context
We have ~10 bounded contexts (§5) and a small founding team. Two failure modes bracket us. On one
side, a "big ball of mud" monolith where contexts share tables and call each other's internals — fast
to start, impossible to reason about or extract later. On the other, a microservices fleet — clean on
a slide, but for a pre-PMF team it means distributed transactions, network failure handling, and
independent deploy pipelines *before we even know where the true service boundaries are*. Premature
service boundaries drawn from guesses are more expensive to move than in-process module boundaries.

The real constraint: we need **hard internal seams** (so contexts don't rot into each other and can
be extracted when a scaling or team reason actually appears) **without paying distributed-systems tax
before there's a distributed-systems problem.**

## Decision
Build a **modular monolith**: a single deployable codebase partitioned into DDD bounded contexts,
each structured hexagonally (§4.3 — inbound adapter → application → domain → ports → outbound adapter).
Rules that make the seams real:
- Contexts communicate **only** through published interfaces (application-layer commands/queries) and
  **domain events** (ADR-0006) — never by reaching into another context's domain objects or tables.
- Each context owns its tables; no cross-context foreign keys. Cross-context references are by id, and
  cross-context consistency is eventual (via events).
- The build runs as a web process and one or more worker processes **from the same artifact** — a
  modular monolith is a single *codebase/deployable unit*, not necessarily a single OS process.

Extraction to a standalone service later is mechanical: swap the in-process event transport for a
broker (ADR-0006) and the direct application-layer call for an RPC adapter, behind the same port.

## Alternatives Considered

**A. Microservices from day one.**
Rejected. It converts every in-process method call into a network call with its own failure, retry,
and observability burden, and forces us to run N deploy pipelines and datastores with a team too small
to operate them. Worse, the service boundaries would be *guesses* — and a wrong microservice boundary
is far more expensive to redraw (data migration across databases, API versioning) than a wrong module
boundary (a refactor within one codebase). We'd pay maximum cost for boundaries we're least confident
in.

**B. Traditional layered monolith (controllers → services → repositories, no bounded contexts).**
Rejected. It's the fastest possible start and the most reliable path to a big ball of mud. Without
enforced context boundaries, Scheduling ends up joining Billing's tables, Encounter calls Billing's
services synchronously, and by the time we want to extract or scale one area, everything is entangled.
It optimizes month 1 at the cost of month 12 — the opposite of what a platform needs.

## Consequences

**Benefits:**
- One codebase, one deploy, one datastore to operate — matched to team size and pre-PMF velocity.
- In-process calls are debuggable with a stack trace and a single transaction; no distributed tracing
  needed to answer "why did booking fail."
- Hard seams (events + published interfaces) preserve the option to extract hot contexts later without
  a rewrite.

**Tradeoffs / debt we accept:**
- Discipline is manual: nothing at the language level stops a developer from importing across contexts.
  We need lint rules / module-boundary checks and code review to keep seams honest, or they erode.
- The whole app scales as a unit for the web tier (mitigated by separate worker processes for async
  load, and by the read side in ADR-0007).
- A poison deploy affects all contexts; blast radius is the whole app until we extract.

## Revisit When
- A single context develops a **materially different scaling or availability profile** — e.g.,
  Communication or Scheduling needs to scale or deploy independently of the rest, or a context's load
  causes noisy-neighbor CPU/memory contention that separate worker processes can't isolate.
- **OR** the team grows past roughly two independent squads that are blocked on each other's deploys —
  at which point extracting the highest-contention context along its existing event seam is justified.
