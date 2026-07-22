# ADR-0008: FHIR R4 Only at the ABDM Interoperability Boundary

## Status
Accepted

## Context
Two facts sit in tension. (1) India's ABDM ecosystem mandates **FHIR R4** as the wire format for
health-record exchange (ABHA linking, HIP/HIU data sharing) — interop credibility and enterprise deals
depend on speaking it. (2) FHIR resources are designed for *interoperability*, not for being an
operational (OLTP) schema: they are deliberately general, deeply nested, extension-laden, and verbose —
optimized for exchanging records between arbitrary systems, not for the fast, specific reads/writes our
booking and billing flows need. P4 already states the principle ("operational model ≠ interoperability
model"); this ADR decides *where* FHIR lives in the architecture.

The constraint: be fully FHIR-R4-compliant **at the ABDM boundary** without letting FHIR's shape
dictate — and slow down — our internal domain model and queries.

## Decision
**FHIR R4 is a translation layer at the ABDM boundary only; it is never our storage or domain model.**

- Internally, contexts use pragmatic, purpose-built aggregates and Postgres tables (§5, §9).
- The ABDM integration (a gateway/ACL, §5) **translates** between our domain and FHIR R4 resources
  (`Patient`, `Encounter`, `Observation`, `Condition`, `MedicationRequest`, `DiagnosticReport`,
  `DocumentReference`, `Bundle`) only when crossing the boundary — inbound (fetching records as an HIU)
  or outbound (sharing as an HIP).
- **Implementation — HAPI FHIR (ADR-0011).** The boundary ACL is built on **HAPI FHIR**, the mature,
  widely-deployed JVM-native FHIR toolkit: its R4 resource models, parsers/serializers, its validator
  (against base R4 **and** the India-specific ABDM/NDHM profiles), and its REST client. This is a
  primary reason the backend is on the JVM — we consume a battle-tested FHIR implementation rather than
  hand-rolling the compliance-critical parts of the boundary.
- ABHA identifiers, once verified, are stored as a value object on the Patient aggregate (§9.1) — a
  single verified identifier, not a FHIR document graft onto our schema.
- All ABDM exchange is **consent-artifact-gated** and tied to our DPDP consent records (§8): nothing
  crosses the boundary without a matching ABDM consent artifact.
- Interop is **staged**: ABHA linking is optional in v1 and never blocks registration; full HIP/HIU
  data exchange is post-PMF (consistent with ADR-0001's deferral of clinical depth).

## Alternatives Considered

**A. FHIR-native storage (persist FHIR resources as the primary model / adopt a FHIR-server EHR core).**
Rejected. It would make the ABDM boundary trivial (no translation) but poison the entire operational
core: every booking, billing, and dashboard query would navigate general-purpose, deeply nested FHIR
structures instead of tight relational tables, hurting performance and developer velocity across
contexts that have nothing to do with interop. It optimizes the ~1% of operations that cross the ABDM
boundary at the expense of the 99% that don't — the inverse of where our value (the revenue loop) lives.
This directly violates P4.

**B. No FHIR / proprietary interop format.**
Rejected. ABDM requires FHIR R4; a proprietary format forfeits ABHA/HIP/HIU participation, which is
table stakes for interop credibility with larger buyers and for the India-native positioning (§8). We'd
save translation effort now and lose the market's interoperability story — a bad trade for a platform
that wants enterprise expansion.

**C. HL7 v2 messaging.**
Rejected. HL7 v2 is the legacy hospital-integration workhorse, but ABDM standardized on FHIR R4, so v2
solves neither our required boundary nor a current internal need. Adopting it would be building for an
integration surface we don't have.

## Consequences

**Benefits:**
- The operational core stays fast and pragmatic; FHIR's generality is quarantined to one adapter.
- Full ABDM/FHIR-R4 compliance where it's required, preserving interop credibility and enterprise
  optionality — without a platform-wide tax.
- Swapping/upgrading the interop mapping (FHIR profile changes, ABDM spec revisions) touches one
  boundary component, not the domain.

**Tradeoffs / debt we accept:**
- A **bidirectional translation layer** to build and maintain, with mapping tests — our domain ↔ FHIR
  R4, including India-specific ABDM profiles/extensions.
- **Mapping drift risk:** as our domain evolves and as ABDM/FHIR profiles change, the translation must
  be kept in sync; a stale mapping produces non-compliant or lossy exchange. Contract tests against the
  ABDM/FHIR profiles (using HAPI FHIR's validator) are required.
- **HAPI FHIR dependency:** we take on a substantial library (and its transitive footprint / release
  cadence) — accepted, because the alternative is maintaining FHIR internals ourselves. Its version must
  track the JVM/Spring Boot versions in ADR-0011.
- Some information loss/impedance at the boundary is inevitable (our pragmatic model won't map 1:1 onto
  every FHIR field, and vice versa); we must decide and document what is authoritative.
- We carry two representations of clinical data (internal + FHIR-at-boundary) with the reconciliation
  cost that implies.

## Revisit When
- Interop volume grows so large that on-the-fly translation is a measured bottleneck, or partners
  require FHIR-native storage/query semantics we can't satisfy by translation → consider a dedicated
  FHIR store *alongside* (not replacing) the operational model, fed from events.
- **OR** a required integration standardizes on something other than FHIR R4 (e.g., a future ABDM
  revision or a non-ABDM partner), changing what the boundary must speak.
