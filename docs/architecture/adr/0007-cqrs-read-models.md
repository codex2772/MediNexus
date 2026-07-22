# ADR-0007: CQRS Read Models for Analytics and Owner Dashboards

## Status
Accepted

## Context
The owner dashboard is a headline value prop (§2: "owner can't answer 'how many new patients this
month, per doctor, per branch?'"). These queries are analytical: aggregations across patients, leads,
appointments, encounters, and invoices — i.e., **across multiple bounded contexts** — sliced by
facility, doctor, department, and time. Two constraints collide: (1) ADR-0002 forbids cross-context
table joins (each context owns its tables, references are by id), so there is no single schema to join
for these reports; and (2) running heavy multi-table aggregations against the OLTP tables competes for
the same Postgres resources as live booking and billing — and clinic load is bursty (§17: 9–11am and
5–8pm peaks), exactly when the owner is also refreshing dashboards.

The constraint: serve cross-context analytical reads **without** violating context boundaries and
**without** letting reporting load degrade the transactional write path during peak clinic hours.

## Decision
Apply **CQRS on the read side**: maintain denormalized **read models** (materialized views of the data
optimized for specific queries), built by **projectors that consume domain events** (ADR-0006) from
across contexts. Dashboards and analytics query these read models, never the OLTP aggregate tables
directly.

- Projectors subscribe to events (`PatientRegistered`, `LeadConverted`, `AppointmentBooked`,
  `AppointmentNoShowMarked`, `EncounterSigned`, `InvoiceIssued`, `PaymentReceived`, …) and update
  purpose-built read tables (e.g., `owner_overview_daily`, `doctor_performance`, `funnel_by_source`).
- Read models are **tenant-scoped** and can be rebuilt by replaying events (bounded by ADR-0006's
  retention).
- **Scope discipline:** CQRS is applied **only to the read/analytics side** where it pays. We do
  **not** impose command/query separation across the whole application — the transactional write path
  stays as plain aggregate reads/writes. Over-applying CQRS everywhere would be needless complexity.

## Alternatives Considered

**A. Query the OLTP tables directly for analytics.**
Rejected on two independent grounds. First, it can't be done cleanly: the data lives in separate
context-owned schemas with no cross-context joins permitted (ADR-0002), so "just join the tables" isn't
available without breaking the architecture. Second, even where joinable, heavy aggregations contend
with live booking/billing for the primary's resources during the exact peak hours when both are busiest
— turning the owner's dashboard refresh into a source of front-desk latency. A read replica helps with
the contention but not with the cross-context-join problem.

**B. A full data warehouse / BI stack from day one (ETL → warehouse → BI tool).**
Rejected as premature (but it's the likely future). It's the right tool for ad-hoc, exploratory, high-
volume analytics — and overkill for the fixed set of KPIs a clinic owner needs now. It adds ETL
pipelines, a second data store, and hours-scale data latency, when the owner wants near-real-time
"today's numbers." We adopt event-driven read models now and graduate to a warehouse when analytical
needs become genuinely ad-hoc (see Revisit).

**C. Postgres materialized views refreshed on a schedule.**
Rejected as the primary mechanism (viable as a tactical interim for a single report). Scheduled
`REFRESH MATERIALIZED VIEW` still runs the heavy cross-context query against OLTP on each refresh
(reintroducing option A's contention, just batched), still can't join across context boundaries
cleanly, and offers coarse, refresh-interval-bound freshness. Event-driven projections update
incrementally, respect context boundaries (they consume published events, not foreign tables), and
give finer freshness.

## Consequences

**Benefits:**
- Fast dashboard reads from tables shaped for exactly the queries asked, with no OLTP contention.
- Respects context boundaries — projectors consume the *public* event contract, not private tables, so
  analytics doesn't couple contexts together.
- Read models are rebuildable and independently scalable (can live on a replica or separate store).

**Tradeoffs / debt we accept:**
- **Eventual consistency in dashboards:** numbers lag live state by projection latency. Acceptable for
  analytics (an owner doesn't need to-the-second revenue), but must be communicated in the UI ("as of
  HH:MM") so it isn't mistaken for a real-time ledger.
- Extra code and storage: every KPI surface needs a projector and a read table, plus rebuild/backfill
  tooling and handling for projector lag or failure.
- Read models can drift from source if a projector has a bug; correctness depends on idempotent,
  replayable projectors and reconciliation checks.
- Adds a second consistency model to reason about alongside the transactional side.

## Revisit When
- Analytics needs become **ad-hoc and exploratory** beyond the fixed KPI set (owners/analysts wanting
  arbitrary slice-and-dice, cohort analysis, data export) — introduce a proper warehouse/BI layer fed
  from the event stream, keeping these read models for the operational dashboard.
- **OR** projection maintenance cost (number of bespoke read models) grows unwieldy, suggesting a
  generalized analytics store instead of hand-built projections.
- **OR** dashboard freshness requirements tighten to genuinely real-time, requiring a different
  streaming-aggregation approach.
