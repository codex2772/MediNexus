# ADR-0001: v1 Scope — Ship the Revenue Loop, Defer the Rest as Reserved Seams

## Status
Accepted

## Context
The product vision names 12+ modules (CRM, EMR/EHR, pharmacy, lab, radiology, IPD/beds/OT,
insurance/claims, HR/payroll, inventory, analytics, AI). A small founding team with finite runway
cannot build all of them before reaching product-market fit, and the incumbents we'd be matching
feature-for-feature (Epic, Cerner, Salesforce Health Cloud) have decades of head start and enormous
switching costs. Every module we build before PMF is runway spent on a bet we haven't validated.

The forcing constraint is therefore **not "what should the platform eventually do"** — it's
**"what is the smallest slice an Indian SMB multi-specialty clinic will pay for in month one, that
also seeds expansion?"** The answer is the money-and-front-office loop: clinics bleed cash on
enquiry leakage, no-shows, and manual billing — problems that are a CRM/ops problem, not a clinical
one, and that carry the highest willingness to pay.

A second, subtler constraint: cutting scope naively (e.g., "appointments + billing only") breaks the
loop. You cannot generate an accurate bill or a meaningful follow-up without capturing *some* clinical
outcome of the visit, and doctors won't adopt a system that gives them nothing at the point of care.
So the cut has to be surgical, not blunt.

## Decision
**v1 is the Revenue Loop plus the platform spine, and nothing else.**

**In scope for v1:**
- Platform spine: Tenant/Org, Identity & Access (RBAC×ABAC), Audit & Compliance, event backbone.
- The loop: **Lead/Growth → Scheduling → Encounter (clinical-lite) → Billing & Payments →
  Communication (WhatsApp/SMS) → Follow-up**, plus Patient CRM and the owner Analytics read model.
- "Clinical-lite" explicitly **includes** a minimal Encounter (vitals, SOAP-lite notes, diagnosis
  codes, e-prescription) — because it is required to bill accurately and to drive follow-ups, and it
  seeds the patient timeline. It **excludes** deep EMR depth (order sets, care plans, clinical
  decision support, structured longitudinal records, specialty-specific charting).

**Deferred — named bounded contexts with reserved integration seams, designed-for but not built:**
deep EMR, Pharmacy, Lab/LIS, Radiology/RIS, IPD/Beds/OT, Insurance/Claims/TPA/PMJAY, HR/Payroll,
Inventory. Each has a defined place in the domain map (§5) and event contracts it will consume, so
adding it later is an extension, not a re-architecture.

## Alternatives Considered

**A. Full-suite build (match the incumbent feature list before launch).**
Rejected. This is the most expensive path to the least defensible position. It spends 18–36 months of
runway before a single paying customer validates the wedge, and lands us competing on the incumbents'
home turf (clinical depth, claims) where their switching costs and installed base are strongest. It
also forces premature commitment to domain models for contexts (claims, IPD) whose requirements we
don't yet understand from real usage.

**B. Pure appointments + billing, zero clinical capture.**
Rejected. It looks leaner but actually breaks the value loop. Without any encounter data: bills
default to manual entry (the exact pain we're removing), follow-up scheduling has no clinical trigger,
there's no patient timeline to retain patients, and — critically — doctors get no reason to touch the
system, so adoption stalls at the front desk. The clinical-lite encounter is the cheapest possible
addition that keeps the loop whole; cutting below it is a false economy.

**C. EMR-first (lead with clinical depth to establish credibility).**
Rejected. Deep EMR is a switching-cost fortress *for the incumbent*, not for us — no clinic rips out
a working clinical system to try a startup's EMR. It carries the highest liability and regulatory
surface, the lowest differentiation for SMB (they mostly need "good enough" charting), and the lowest
willingness to pay relative to build cost. We touch clinical only as much as the revenue loop demands,
and expose depth later via ABDM interop (ADR-0008) rather than by out-building Epic.

## Consequences

**Benefits:**
- Fastest credible path to PMF and revenue; runway spent on a validated bet.
- A coherent, demoable end-to-end story (§13.1) instead of twelve half-built modules.
- Reserved seams mean expansion is additive; the event backbone (ADR-0006) is the extension point.
- Pharmacy/Lab — the next revenue captures for a multi-specialty clinic — reuse Encounter + Billing we
  already own, so expansion compounds rather than restarts.

**Tradeoffs / debt we accept:**
- We will be perceived by some buyers as "just a CRM," and will lose deals that require pharmacy/lab/
  claims on day one. We accept losing those deals in exchange for focus.
- Reserved seams impose real design tax *now*: the domain map, event envelope, and IDs must anticipate
  contexts we aren't building, or the seams won't actually hold.
- Constant scope-creep pressure from doctors and design partners toward full EMR. Holding the line is
  an ongoing organizational cost, not a one-time decision.
- "Clinical-lite" is a fuzzy boundary that will need active policing to avoid drifting into deep EMR by
  accretion.

## Revisit When
- A validated PMF signal appears — e.g., **≥ 25 paying clinics with ≥ 6-month logo retention and net
  revenue retention > 100%** — at which point we open the *first* expansion context (Pharmacy).
- **OR** a concrete design-partner/enterprise deal that is contingent on a deferred context (e.g., a
  chain that will sign only with Lab/LIS) and is large enough to justify pulling that context forward.
- **OR** the clinical-lite boundary is observed drifting — if > ~20% of encounter-related requests are
  for deep-EMR features, re-scope deliberately rather than by accretion.
