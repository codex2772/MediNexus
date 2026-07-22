# ADR-0011: Java + Spring Boot as the Backend Stack

## Status
Accepted — **supersedes [ADR-0003](0003-backend-nestjs.md)** (TypeScript + NestJS).

## Context
ADR-0003 chose TypeScript + NestJS, optimizing for a single language across the stack, fast pre-PMF
velocity, and an I/O-bound workload. Three things about *this* product change that calculus enough to
warrant switching backends before we've written the code that would make the switch expensive:

1. **The interop boundary is FHIR, and the best FHIR toolkit is Java.** ADR-0008 makes FHIR R4 at the
   ABDM boundary a first-class India requirement. **HAPI FHIR** is the most mature, widely-deployed FHIR
   implementation in existence, and it is JVM-native. On Node we would hand-roll or thinly wrap FHIR
   parsing/validation/profiling for a *compliance-critical* boundary — exactly where we least want to be
   the ones maintaining the hard part. This alone is a strong pull toward the JVM.

2. **Bounded-context enforcement and the outbox can be framework-provided, not hand-built.** ADR-0002
   depends on *hard* module seams and ADR-0006 on a transactional outbox. On Node those are conventions
   we police (lint rules, code review) and custom infrastructure we build and operate. **Spring
   Modulith** provides *verified* module boundaries (a build-breaking test) and a native **Event
   Publication Registry** that is a transactional outbox out of the box — turning two things we'd
   otherwise engineer into framework guarantees (see ADR-0006 for the outbox consequence).

3. **The old "Node wins on I/O concurrency" argument is largely neutralized.** ADR-0003 leaned on the
   workload being I/O-bound. **Java 21 virtual threads (Project Loom)** give the JVM cheap,
   massively-concurrent blocking I/O with a straight-line programming model — closing the gap that
   historically favored Node's event loop for webhook/gateway/consumer fan-out.

Layer on top: the buyers we expand into (multi-branch chains, then enterprise/hospital) live in a
Java-dominant integration world, and the hiring pool for **long-lived, regulated, correctness-critical
healthcare backends** skews JVM. The single-language advantage of ADR-0003 is real but shrinking —
backend and frontend specialize anyway, and we can recover cross-boundary type safety through OpenAPI
codegen (see ADR-0009) rather than shared source.

The cost we're knowingly paying: two languages across the stack (Java backend, TypeScript frontend)
and more ceremony/verbosity than NestJS. We judge that the ecosystem maturity for FHIR, enforced
modularity, transactional eventing, and enterprise-healthcare longevity outweighs it.

## Decision
Build the backend on **Java 21 (LTS) with Spring Boot 3.5.x** (Spring Framework 6.x), structured as a
Spring Modulith modular monolith, built with Gradle.

**Language & runtime — Java 21 LTS.**
- Java 21 is a current LTS with the widest battle-tested library/tooling/hosting support, and it is the
  release that finalized **virtual threads** — which we enable for the web tier and event consumers so
  blocking I/O (WhatsApp/payment/ABDM calls, DB) scales without reactive-code complexity.
- Forward path: **Java 25 (LTS, Sep 2025)** and **Spring Boot 4.x** are tracked and adopted once our
  load-bearing dependencies (Spring Modulith, HAPI FHIR, the Postgres driver) certify against them.
  We deliberately run the proven LTS now rather than the newest, given the compliance surface.

**Build tool — Gradle (Kotlin DSL).** See sub-decision below.

**Module system — Spring Modulith.** See sub-decision below. Bounded contexts (ADR-0002) are Spring
Modulith application modules (packages) within the monolith, with boundaries **verified in CI**.

**How the framework maps onto existing ADRs:**
- **ADR-0002 (modular monolith):** contexts = Modulith modules; `ApplicationModules.of(App.class).verify()`
  fails the build on illegal cross-module access — the seams are enforced, not just reviewed.
- **ADR-0005 (RLS multi-tenancy):** Hibernate multi-tenancy (`CurrentTenantIdentifierResolver` +
  `MultiTenantConnectionProvider`) sets `app.current_tenant` per transaction — details in that ADR.
- **ADR-0006 (outbox/events):** Spring Modulith Event Publication Registry *is* the transactional
  outbox — that ADR is re-derived accordingly.
- **ADR-0007 (CQRS read models):** projectors are Modulith event listeners writing read tables.
- **ADR-0008 (FHIR boundary):** HAPI FHIR implements the boundary ACL.
- **ADR-0009 (SPA + BFF):** the BFF collapses into the Spring edge (Spring Security / Spring Cloud
  Gateway); no separate Node runtime — details in that ADR.
- **ADR-0010 (AI tier):** consumers are Modulith listeners calling the LLM via the Anthropic Java SDK /
  Spring `RestClient`.
- **RBAC×ABAC (§7):** Spring Security method security + a policy layer for the ABAC predicates.
- **Persistence:** Spring Data JPA / Hibernate over Postgres (ADR-0004), Flyway for migrations.

### Sub-decision A — Build tool: **Gradle (Kotlin DSL)** over Maven
Our repo is a deliberately multi-module modular monolith (ADR-0002) whose module count *grows* as
contexts are added. The daily inner-loop cost of building that is where the two tools diverge most:
- **Gradle** — incremental compilation, the build cache, and the configuration cache mean only changed
  modules and their dependents rebuild; its subproject model and **version catalogs** give clean,
  type-safe multi-module dependency management (Kotlin DSL is statically checked). This compounds every
  day for the team as modules multiply.
- **Maven** — declarative, boringly predictable, best-in-class IDE support, and Spring's docs are
  Maven-first; but the reactor tends toward fuller rebuilds, so inner-loop time grows with module count.

We pick **Gradle with the Kotlin DSL**: the incremental-build/multi-module advantage is precisely
aligned with how this codebase is structured, and type-safe build scripts fit our "typed everything"
ethos. **Accepted tradeoff:** Gradle's DSL has a steeper learning curve and is less "boring" than Maven,
and we forgo Maven's slightly smoother onboarding and Spring-docs alignment — mitigated by a
convention-plugin that centralizes the shared build logic so individual module scripts stay tiny.

### Sub-decision B — Modularity: **adopt Spring Modulith**, don't rely on conventions alone
The alternative is plain Gradle-subproject-per-context plus package-private visibility. That does give
*compile-time* boundary enforcement (a module can't import what it doesn't declare a dependency on) —
genuinely useful. But it forces coarse subproject boundaries early (premature module proliferation) and
gives us nothing for the outbox or for module-scoped testing/documentation.

**Spring Modulith** adds, specifically:
- **Verified boundaries** at the *package* level within one deployable — contexts can be packages, not
  separate subprojects, and `verify()` still breaks the build on illegal cross-context references. We
  get ADR-0002's seams without paying for a subproject per context up front.
- The **Event Publication Registry** — a native transactional outbox (ADR-0006), deleting custom
  outbox machinery.
- `@ApplicationModuleTest` slices and module-canvas **documentation** generation.

**Decision:** contexts live as **Spring Modulith modules (packages)** in the monolith, verified in CI;
reserve **Gradle subprojects** for genuinely separable layers (shared-kernel, api-contracts,
app-bootstrap) rather than one-per-context, avoiding module sprawl while keeping fast builds.

## Alternatives Considered

**A. Stay on TypeScript + NestJS (the incumbent, ADR-0003).**
Rejected now — this is the decision being superseded, so it deserves an honest re-examination rather
than a dismissal. NestJS remains an excellent framework and the single-language/shared-types benefit is
real. We move off it because the three forces in Context outweigh that benefit *for this product*:
we'd own a hand-rolled FHIR/ABDM boundary in TS (highest-risk place to be the maintainer), we'd build
and operate custom outbox + boundary-enforcement machinery that Spring Modulith gives for free, and
virtual threads erase the I/O-concurrency edge NestJS was partly chosen for. The switch cost (two
languages, lost shared types) is real but *lowest now*, before the backend exists — waiting only raises
it. Shared types are recovered via OpenAPI codegen (ADR-0009).

**B. Kotlin + Spring Boot (JVM, but not Java).**
Rejected — and the closest alternative. Kotlin on Spring is first-class: null-safety, far less
ceremony than Java, coroutines. We choose Java over Kotlin for the mundane but decisive reasons: the
**largest** hiring pool for enterprise-healthcare backends, and maximum documentation/example/tooling
maturity (every Spring, Spring Modulith, and HAPI FHIR example is Java-first). Kotlin's conciseness is a
nice-to-have, not a differentiator that moves the product. Crucially this is **low-regret**: Kotlin and
Java interoperate seamlessly on the JVM, so we can introduce Kotlin per-module later where its ergonomics
pay off, without a migration.

**C. Go.**
Rejected — same core reasoning as ADR-0003 (spartan domain modeling; more boilerplate for rich
aggregates/value objects), now *reinforced* by the FHIR requirement: there is no Go FHIR toolkit
remotely as mature as HAPI, so Go would make the compliance-critical boundary harder, not easier. Go
stays a candidate for a *specific* extracted high-concurrency service later (ADR-0002), not the core.

**D. C# / .NET (ASP.NET Core).**
Rejected. A genuinely strong typed enterprise stack with excellent performance and a capable FHIR
library (Firely .NET SDK). But nothing about our context tips us toward the Microsoft ecosystem over the
JVM: Indian healthcare integration, the FHIR/ABDM tooling gravity (HAPI), Spring Modulith's specific
fit for our modular-monolith + outbox needs, and hiring all favor the JVM. Choosing .NET would mean
giving up Spring Modulith's exact-fit features for no offsetting advantage.

## Consequences

**Benefits:**
- **HAPI FHIR** de-risks the ABDM boundary (ADR-0008) — we consume a mature toolkit instead of
  maintaining FHIR internals.
- **Spring Modulith** converts ADR-0002's seams into a build-breaking check and provides the ADR-0006
  outbox natively — less custom infrastructure to build, test, and operate.
- Mature, deep ecosystem for transactions, security (Spring Security for RBAC×ABAC + the BFF edge),
  data access (Hibernate multi-tenancy for the RLS mechanism, ADR-0005), and enterprise integration —
  the areas that dominate a correctness-critical healthcare backend.
- **Virtual threads (Java 21)** give high-concurrency blocking I/O without reactive complexity.
- Best-in-class testing (JUnit 5, Mockito, Testcontainers, `@ApplicationModuleTest`) — see §18.
- Large, durable hiring pool for the regulated/enterprise buyers we expand toward.

**Tradeoffs / debt we accept:**
- **Two languages across the stack** (Java + the React/TS frontend). We lose ADR-0003's shared
  DTO/event types; recovered as generated TS clients from the OpenAPI spec (ADR-0009), which is a
  build step and a drift risk to manage in CI.
- More ceremony and verbosity than NestJS; raw prototyping of trivial CRUD is slower (offset heavily by
  Spring Boot starters and Modulith for the non-trivial parts).
- **JVM operational profile**: higher memory/startup footprint than Node. Mitigations: virtual threads,
  Class Data Sharing / AppCDS for startup, and GraalVM native image reserved for any startup-sensitive
  (e.g., serverless) service later. GC/heap tuning is a competency the team must hold.
- Gradle + Spring Modulith each add a learning curve (sub-decisions A/B) — accepted for their
  structural payoffs.

## Revisit When
- A context extracted per ADR-0002 has a profile where a **different runtime is clearly better** (e.g.,
  an extreme-concurrency edge service → Go, or a startup-latency-sensitive serverless function →
  GraalVM native / a lighter runtime) — decide polyglot **for that service only**, not the core.
- **OR** JVM operational cost (memory/startup) becomes a *measured* problem for our deployment model
  that virtual threads + AppCDS/GraalVM can't resolve.
- **OR** team/ergonomics reality makes **Kotlin** clearly preferable — adopt it incrementally per-module
  (no migration needed), without reopening the JVM decision itself.
