# ADR-0009: React SPA with a Backend-for-Frontend

## Status
Accepted

## Context
P7 makes the web app "just the first client" — the WhatsApp bot and partner APIs are peer clients over
the same API-first backend. The primary v1 user is a **clinic front desk / doctor on a desktop or
tablet during clinic hours**: an internal, interaction-heavy operational tool (booking grids, check-in,
charting, billing) used by authenticated staff — not a public, SEO-driven, content site. That user
profile, and the requirement that multiple client types hit a coherent API, shape this choice.

> **Re-derived for the Java + Spring Boot backend (ADR-0011).** ADR-0003 originally justified the SPA/BFF
> partly by *shared TypeScript types across a NestJS backend and the frontend*. That benefit is gone now
> that the backend is Java — which forces an explicit decision on where the BFF runs (below), and
> changes how client/server types stay in sync (OpenAPI codegen instead of shared source). The frontend
> itself remains **React + TypeScript** — a client-side choice independent of the backend language.

## Decision
Build the web client as a **React single-page application**, served through a **Backend-for-Frontend
(BFF)** layer (the "API Gateway / BFF" in §4.2) that handles authN, tenant resolution from the JWT,
rate limiting, and request aggregation/shaping for the web client.

- The SPA is one client of the API; the **WhatsApp bot and partner API are peer clients** of the same
  underlying context APIs (P7). The BFF may tailor payloads per client without duplicating domain logic.
- **BFF stack — collapses into the Spring Boot edge; NOT a separate Node layer.** With the backend on
  the JVM (ADR-0011), a standalone Node BFF would reintroduce a second language and runtime purely for
  the edge — extra ops, deploy, and hiring surface — and its original rationale (shared TS types with a
  Node backend) no longer exists. The BFF's responsibilities (authN, JWT→tenant resolution, rate
  limiting, per-client request aggregation/shaping) are squarely what **Spring Security** and **Spring
  Cloud Gateway** do well. So the "API Gateway / BFF" in §4.2 is a **Spring module / Spring Cloud
  Gateway** in front of the modular monolith — one runtime to operate.
- **Client/server type safety via OpenAPI codegen.** The backend publishes an OpenAPI spec (§12);
  the React app's typed API client is **generated** from it (e.g. `openapi-typescript` /
  `openapi-generator`) in CI. This recovers most of the lost shared-types benefit; the generated client
  drifting from the spec is caught at build time.
- A shared **design system / component library** underpins the SPA for consistency and velocity.
- **Public/patient-facing surfaces are treated separately** from this internal SPA: patient
  interactions in v1 go through the WhatsApp bot (booking, reminders, receipts), and any future public
  marketing site or patient portal that needs SEO/first-paint optimization is a distinct, server-
  rendered surface — not shoehorned into this internal SPA.

## Alternatives Considered

**A. Server-side-rendered app (e.g., Next.js SSR / MPA).**
Rejected for the *internal* app (kept in reserve for public surfaces). SSR's headline wins — SEO and
fast first paint for anonymous visitors — are irrelevant to an authenticated, behind-login operational
tool that staff keep open all day. For a stateful, real-time-ish front desk (live slot grids, check-in
status), an SPA's rich client-side interactivity and in-app state are a better fit, and the SPA+BFF
split keeps the API-first contract clean for the peer clients. We explicitly reserve SSR for the
public marketing site / patient portal if and when those need it (see Revisit) — SSR is the right tool
there, the wrong default here.

**B. Native mobile app first (iOS/Android).**
Rejected for v1. The buyer's primary workflow is a desktop/tablet front desk; a native app is
disproportionate build+maintenance cost for that. The *patient's* mobile need is served by the
WhatsApp bot (India is WhatsApp-native, §8) without an app install. A staff mobile/React Native app is
a plausible later addition, not a v1 need.

**C. Traditional server-rendered multi-page app with server-side session state (no SPA, no BFF).**
Rejected. Simplest to build, but yields a clunkier UX for a high-interaction operational tool (full
page reloads on every action at a busy front desk), and it tends to entangle presentation with backend
request handling — weakening the API-first, multi-client posture P7 requires. It optimizes initial
build simplicity over daily-use ergonomics and client extensibility.

## Consequences

**Benefits:**
- Rich, responsive UX suited to an all-day operational tool; client-side state for live grids/status.
- Genuinely API-first: the BFF fronts the same context APIs the WhatsApp bot and partners use, so no
  client is privileged with backdoor domain access (P7 upheld).
- **One backend runtime.** Folding the BFF into the Spring edge means no separate Node service to build,
  deploy, secure, or on-call — a real operational saving for a small team, and auth/tenant resolution
  live in one place with the rest of Spring Security.
- OpenAPI-generated clients catch client/server contract drift at build time.
- The BFF centralizes cross-cutting concerns (auth, tenant resolution, rate limiting) at the edge,
  keeping context APIs clean.

**Tradeoffs / debt we accept:**
- SPAs have weaker SEO and slower first paint — irrelevant for the internal app, but it means any
  future public/patient surface must be built as a **separate** SSR surface rather than reusing this
  codebase (accepted, and explicitly designed for).
- **The frontend team doesn't own a JS-native BFF** they could shape freely; they consume a
  Spring-owned edge + a generated client instead. Accepted tradeoff for single-runtime ops — revisited
  only if frontend velocity is measurably bottlenecked on backend edge changes (see Revisit).
- We lose *shared-source* types across the boundary (Java↔TS); mitigated by OpenAPI codegen, which is a
  build step and a spec-accuracy discipline to maintain, not free.
- The BFF is an extra hop/layer to build and operate; it must not become a dumping ground for domain
  logic (which belongs in the contexts) — a governance risk to watch.
- SPA concerns to own: client bundle size/performance, client-side auth-token handling, and accessible
  state management for a data-dense UI.

## Revisit When
- A **public patient portal or marketing site** with real SEO/first-paint requirements is prioritized —
  stand up a separate SSR surface (this ADR already anticipates that as a distinct app, not a change to
  the internal SPA).
- **OR** staff demand for offline/native capabilities (e.g., field/home-visit use) justifies a native
  or React Native client.
- **OR** frontend velocity is measurably bottlenecked on the Spring-owned edge (every UI-shaping change
  requiring a backend PR) — reconsider a thin, frontend-team-owned BFF (Node or Spring), accepting the
  extra runtime for the autonomy.
