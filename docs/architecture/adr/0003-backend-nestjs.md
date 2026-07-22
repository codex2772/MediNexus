# ADR-0003: TypeScript + NestJS for the Backend

## Status
**Superseded by [ADR-0011](0011-backend-java-spring-boot.md)** (Java + Spring Boot).

> This record is retained intact as the historical rationale for the original choice. It reflects what
> we knew and optimized for at the time; the reasoning for moving off it — HAPI FHIR, Spring Modulith
> (verified boundaries + native outbox), and Java 21 virtual threads neutralizing the I/O argument — is
> in ADR-0011. Do not edit the content below; supersede, don't rewrite history.

## Context
We need to pick one backend language/framework and commit — churn here is expensive because it touches
every context. The constraints that matter for *this* team and *this* product:
- **Small team, high velocity.** Fewer languages and less ceremony beats theoretical purity.
- **Correctness in money and clinical data.** Invoices, payments, dosages, and consent state are
  domains where a runtime type error is a real-world harm, not a cosmetic bug. Static typing earns its
  keep here.
- **The frontend is a browser SPA (ADR-0009) written in TypeScript**, and much of the async surface
  (WhatsApp webhooks, event consumers, gateway I/O) is I/O-bound, not CPU-bound.
- **The module system must map cleanly onto our bounded contexts (ADR-0002).**

The decision is therefore not "best language in the abstract" but "best fit for a typed, I/O-bound,
DDD-structured backend built by a small team that also writes TypeScript on the frontend."

## Decision
Use **TypeScript on Node.js with the NestJS framework**. NestJS's first-class module system maps
directly onto bounded contexts; its dependency-injection and provider model make hexagonal
ports/adapters (§4.3) idiomatic; decorators give us clean controllers, validation pipes, and guards
for the RBAC×ABAC checks (§7). One language (TypeScript) spans backend, frontend, and shared domain
types (DTOs, event schemas), eliminating a translation layer and a second hiring pool.

## Alternatives Considered

**A. Java + Spring Boot.**
Rejected — but it was the closest call. Spring is the gold standard for large typed backends, with the
richest ecosystem for DDD, transactions, and enterprise integration. We rejected it because: (1) it
splits the stack into two languages (Java backend, TS frontend), doubling context-switching and the
hiring surface for a small team; (2) its ceremony and startup/iteration weight slow pre-PMF velocity;
(3) our workload is predominantly I/O-bound, where the JVM's threading strengths are less decisive.
Spring's advantages (mature concurrency, huge ecosystem) become compelling exactly at the scale where
ADR-0002's "extract a service" trigger fires — so this is a decision we can revisit *per extracted
service* rather than for the monolith.

**B. Go.**
Rejected. Excellent for I/O concurrency and operational simplicity, and strong for the network-heavy
contexts. But it is deliberately spartan for domain modeling — lighter ORM/DDD ergonomics, more
boilerplate for rich aggregates and value objects, and no shared types with a TS frontend. For a
domain-heavy product built fast by a small team, the modeling friction outweighs the runtime crispness
at our current scale.

**C. Python (Django/FastAPI) or Ruby (Rails).**
Rejected. Highest raw prototyping speed, but dynamic typing is a poor fit for financial and clinical
correctness — the classes of bug static typing eliminates are precisely the ones that hurt most here.
Optional type hints (mypy/Sorbet) narrow the gap but don't match TS's end-to-end, frontend-shared type
safety.

## Consequences

**Benefits:**
- One language across the stack; shared DTO/event/domain types prevent client/server drift.
- NestJS modules ⇄ bounded contexts, DI ⇄ ports/adapters — the framework reinforces ADR-0002 instead
  of fighting it.
- Large, fast-moving hiring pool; rich async/webhook ecosystem for WhatsApp/payments/ABDM integrations.

**Tradeoffs / debt we accept:**
- Node is single-threaded per process and weak at CPU-bound work. We must keep heavy computation
  (document processing, any local ML) off the request path — offload to worker processes or external
  providers (AI in ADR-0010 goes to the model provider, not local inference).
- The Node/npm ecosystem is faster-moving and less curated than the JVM's; supply-chain hygiene
  (lockfiles, dependency scanning, SBOM — §14) is non-negotiable, not optional.
- TypeScript's type safety is compile-time only and erased at runtime; we still need runtime validation
  (DTO validation pipes, schema checks) at every trust boundary.

## Revisit When
- A specific context becomes **CPU-bound** (e.g., heavy in-process document/image processing or local
  inference) such that Node's single-threaded model is a measured bottleneck — reconsider the language
  **for that extracted service only** (ADR-0002 makes this a local decision, not a global rewrite).
- **OR** hiring/operational reality shifts decisively (e.g., the team becomes JVM-centric) such that
  the one-language advantage no longer holds.
