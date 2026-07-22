# ADR-0005: Shared-Schema Multi-Tenancy Enforced by Row-Level Security

## Status
Accepted

## Context
Clinova is multi-tenant: many clinic organizations share the platform. P3 makes the non-negotiable
constraint explicit — **the database, not the application, enforces tenant isolation** — because a
single missing `WHERE tenant_id = ?` in application code would otherwise leak PHI across clinics, and
that class of bug is inevitable in a large codebase written by humans. The *principle* (engine-enforced
isolation) is settled; this ADR decides the *mechanism and the isolation topology*, and how it evolves
as tenants grow from solo clinics to multi-branch chains.

Cost also constrains us: at pre-PMF scale, standing up isolated infrastructure per tenant is
prohibitively expensive and operationally heavy for a small team. But some future enterprise/chain
tenants will demand blast-radius or data-residency isolation. The mechanism must start cheap and offer
a staged path to stronger isolation without a re-architecture.

## Decision
**Shared database, shared schema, `tenant_id` on every domain row, isolation enforced by PostgreSQL
Row-Level Security.**

- `tenant_id` = the Organization id; `facility_id`/`department_id` are ABAC *scoping* columns (§6),
  not separate tenants.
- Each tenant-scoped table has RLS enabled with a policy binding rows to a session variable:
  ```sql
  CREATE POLICY tenant_isolation ON <table>
    USING (tenant_id = current_setting('app.current_tenant')::uuid);
  ```

**Setting `app.current_tenant` per request — the concrete Java/Spring/Hibernate mechanism (ADR-0011):**
- A **`OncePerRequestFilter`** resolves the tenant id from the **verified JWT** and stores it in a
  request-scoped **`TenantContext`** — set **only** from the trusted token, never from client-supplied
  input (path/query/body).
- Hibernate is configured for **discriminator-based multi-tenancy**: a **`CurrentTenantIdentifierResolver`**
  reads the id from `TenantContext`, and a **`MultiTenantConnectionProvider`** binds it onto the JDBC
  connection at **checkout** and clears it on **release**.
  - **Mechanism (validated, ratified):** the provider runs at connection *checkout*, which is *before*
    Hibernate opens the transaction — so a transaction-local `SET LOCAL app.current_tenant` there would
    be a **no-op** (an earlier draft of this ADR specified `SET LOCAL`; that was wrong in practice).
    The provider instead issues **session-scoped** `SELECT set_config('app.current_tenant', ?, false)`
    on checkout and `SELECT set_config('app.current_tenant', '', false)` on release. **Reset-on-release**
    is what stops a pooled connection from carrying a stale tenant into the next checkout.
  - **This is proven, not asserted:** `PoolSafetyIntegrationTest` (Hikari pool pinned to 1) shows an
    unset/empty GUC is fail-closed (0 rows, *not* open) and that a connection reused after an exception
    mid-transaction comes back with a blank GUC — no leak into the next checkout.
  - **Async writers set the tenant on their own connection.** A listener's transaction opens before its
    method body runs, so it binds the tenant onto the bound connection via Hibernate `doWork` +
    transaction-local `set_config` before writing (see the audit listener).
- **Defense in depth:** Hibernate **`@Filter`/`@FilterDef`** on tenant-scoped entities (auto-enabled
  from `TenantContext`) applies an app-tier `tenant_id` predicate as well — but RLS remains the
  authoritative engine backstop. The application DB role **cannot** `BYPASSRLS`.
- **Non-JPA paths** (native queries, Flyway migrations, JDBC batch jobs, event listeners running outside
  a web request) must set `app.current_tenant` explicitly at their transaction boundary — covered by the
  RLS-isolation test (§18).
- Redis keys and object-store prefixes are tenant-namespaced; cache entries and any distributed
  slot-hold locks are tenant-scoped so the isolation guarantee extends beyond Postgres. Redis is
  accessed via **Spring Data Redis (Lettuce)**; where distributed-lock primitives are wanted for slot
  holds, use **Redisson** `RLock` — though Postgres advisory / `SELECT … FOR UPDATE` locks are preferred
  for slot holds to avoid putting a second system on the booking critical path.

**Staged isolation path (same codebase, escalating isolation):**
| Stage | Model | Trigger |
|-------|-------|---------|
| Now | Shared schema + RLS | default |
| Later | Schema-per-tenant | a large chain needs blast-radius isolation |
| Enterprise | Dedicated DB/instance | data-residency/regulatory contract |

## Alternatives Considered

**A. Application-only tenant filtering (no RLS).**
Rejected outright — it violates P3. It puts the entire isolation guarantee on every developer
remembering a `WHERE tenant_id` on every query forever. In healthcare, the first forgotten clause is a
reportable PHI breach. RLS costs a small amount of query overhead to make that entire bug class
impossible at the engine.

**B. Schema-per-tenant or database-per-tenant from day one.**
Rejected as the *starting* model (but adopted as the staged path). Strong isolation, but at pre-PMF
scale it means running migrations across hundreds/thousands of schemas or databases, connection-pool
fan-out, and per-tenant operational overhead a small team cannot carry — all to solve isolation for
tenants who don't yet require more than RLS provides. We keep it in reserve for the specific tenants
who justify it, rather than imposing its cost on everyone from the start.

**C. Discriminator column with only application enforcement, plus periodic audits.**
Rejected. This is option A with a governance fig leaf. Audits catch leaks *after* they've happened;
RLS prevents them. For PHI, prevention at the engine is the only acceptable posture.

## Consequences

**Benefits:**
- The worst multi-tenant bug class (cross-tenant data leak) is structurally prevented, not merely
  tested for.
- Cheapest operational model for pre-PMF scale — one database, one migration path.
- A concrete, low-drama escalation path to stronger isolation for the tenants who need it, without
  changing application code.

**Tradeoffs / debt we accept:**
- RLS adds per-query planning/filtering overhead; hot paths need correct indexing on `tenant_id` and
  attention in query plans.
- Correctness depends on the session variable being set on **every** connection checkout and cleared on
  release — a connection returned to the pool with a stale or unset `app.current_tenant` would be a
  latent isolation bug. This is enforced by the `MultiTenantConnectionProvider` (checkout/release) and
  **covered by `PoolSafetyIntegrationTest`** (fail-closed on empty GUC; no stale-tenant leak after an
  exception mid-transaction) alongside the RLS-isolation test (§18).
- Noisy-neighbor risk: one large tenant's load/data volume can affect others on shared tables until we
  escalate that tenant's isolation stage.
- The staged path is designed-for but unbuilt; schema-per-tenant migration tooling is future work we've
  committed to, not delivered.

## Revisit When
- **Any** tenant requires data residency or blast-radius isolation that shared schema can't satisfy →
  escalate that tenant to schema-per-tenant or a dedicated instance.
- **OR** the largest tenant's data volume/query load measurably degrades others on shared tables
  (noisy neighbor) despite indexing and read replicas.
- **OR** total tenant/row counts push shared-table performance past acceptable p95 on core booking/
  billing reads (see ADR-0007's targets) even after replica offload.
