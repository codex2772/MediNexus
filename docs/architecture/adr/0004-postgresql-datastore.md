# ADR-0004: PostgreSQL as the Primary Operational Datastore

## Status
Accepted

## Context
Our core domain is relational and integrity-critical: patients, appointments, encounters, invoices,
payments, and a ledger where a lost or double-counted write is a financial or clinical error. We also
need: (1) a hard multi-tenancy backstop enforced *by the engine*, not by application trust (P3,
ADR-0005); (2) transactional writes that span an aggregate and its outbox row in one commit (P6,
ADR-0006); (3) enough flexibility to store value objects (vitals, address, prescription items) without
a table per shape; and (4) India-region data residency (§17).

The constraint is picking a single source-of-truth store that gives strong relational integrity *and*
engine-level row security *and* rich transactions — because the outbox pattern and RLS both depend on
capabilities of the store itself, not the app.

## Decision
Use **PostgreSQL** as the primary operational (OLTP) source of truth for all contexts. We rely on
specific Postgres capabilities as load-bearing:
- **Row-Level Security** for tenant isolation (ADR-0005).
- **Transactional outbox** — aggregate write + `outbox_event` insert in one ACID transaction
  (ADR-0006).
- **JSONB** for value objects and flexible sub-documents (vitals, prescription items, event payloads)
  alongside strongly-typed relational columns.
- Strong constraints (unique indexes, checks, FKs *within* a context) to encode invariants like
  "no double-booked doctor slot" at the database, not just the app.
- Point-in-time recovery for the DR posture (§17).

Object storage (S3-compatible) holds blobs (report PDFs, images); Redis holds ephemeral state (cache,
queues, slot-hold locks) — neither is a source of truth. Postgres is the default for every context;
polyglot persistence is allowed only per the Revisit trigger.

## Alternatives Considered

**A. MySQL / MariaDB.**
Rejected. Capable and widely operated, but weaker on the exact features we lean on: Row-Level Security
is not a native, mature primitive (isolation would fall back to application-only filtering — the thing
P3 forbids), and JSON support and expression indexing are less capable than Postgres's JSONB. Choosing
MySQL would mean reimplementing in the app what Postgres gives us in the engine.

**B. MongoDB (document store as primary).**
Rejected. Our core is a web of relationships (patient↔appointment↔encounter↔invoice↔payment) with
strict money invariants; modeling that in documents pushes referential integrity and multi-entity
transactions into application code, which is fragile precisely where we can least afford it. It also
has no equivalent of RLS for tenant isolation. Document flexibility is real, but we get most of it from
Postgres JSONB without giving up relational integrity or engine-enforced tenancy.

**C. Managed NewSQL (e.g., a distributed SQL engine) from day one.**
Rejected as premature. Horizontal write-scale and global distribution solve problems we do not have at
pre-PMF, single-region scale, while adding cost and operational unfamiliarity. Postgres's vertical
+ read-replica path (§17) covers us well past PMF; distributed SQL is a possible *future* migration,
not a founding choice.

## Consequences

**Benefits:**
- One well-understood, batteries-included store backs tenancy (RLS), eventing (outbox), and rich
  querying — reducing moving parts.
- Invariants live in the schema (constraints/unique indexes), giving a correctness backstop independent
  of application code.
- JSONB gives document-like flexibility for value objects without sacrificing relational guarantees.

**Tradeoffs / debt we accept:**
- Single primary is a vertical-scaling ceiling; we defer horizontal write-scale (accepted — see §17
  scale path: replicas → per-tenant schema for whales → context extraction).
- RLS and heavy JSONB usage add query-planning overhead we must watch (indexing discipline, and
  ADR-0007 offloads analytical reads).
- "Postgres for everything" risks being stretched to workloads it's not ideal for (search, time-series
  at scale) — guarded by the Revisit trigger below.

## Revisit When
- A specific workload outgrows Postgres's sweet spot with **measured** pain: full-text/search relevance
  needs (→ dedicated search store), high-cardinality time-series vitals/telemetry at scale (→ a
  time-series store), or write throughput on the primary that read replicas and per-tenant schema
  (ADR-0005) can't relieve. Such a store is adopted **for that context only** (polyglot persistence),
  with Postgres remaining the default everywhere else.
- **OR** a contract mandates data residency/isolation that shared Postgres cannot satisfy even with
  ADR-0005's staged isolation (→ dedicated instance).
