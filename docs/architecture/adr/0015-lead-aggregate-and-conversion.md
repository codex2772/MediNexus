# ADR-0015: Lead as a First-Class Aggregate, Converting into the Thin Patient

## Status
Accepted

## Context
Lead/Growth is the entry point to the funnel (§5 domain map): an enquiry (referral, walk-in, website,
campaign) is captured, followed up, and eventually **converted into a Patient**. We need to decide
where a Lead lives relative to the Patient aggregate.

Two constraints pull on this:
1. **ADR-0001 keeps Patient clinical-minimal.** Family members, medical timeline, and consent
   management are deferred. Patient is a thin registration record and must stay that way.
2. **Module boundaries are enforced, not aspirational** — `ApplicationModules.verify()` fails the build
   on illegal cross-module dependencies. Whatever we choose is checked.

## Decision
**Lead is its own `lead` Spring Modulith module with its own aggregate, separate from Patient.
Conversion is a one-way dependency: `lead → patient`'s public API; Patient has zero knowledge of Lead.**

- The `lead` module owns the `Lead` aggregate, its lifecycle, the contact log, and the conversion flow.
- On conversion the lead module calls Patient's **public API** (`PatientDirectory.findPatientIdByPhone`
  to dedupe, `PatientRegistrationService.register` to create) — **reusing** patient creation, not
  reimplementing it. Dependency direction is strictly `lead → patient`; `patient` imports nothing from
  `lead` (verified). No cycle.
- Conversion emits `LeadConverted`; capture emits `LeadCaptured`; status changes emit
  `LeadStatusChanged` — all through the same Modulith event/audit rail proven three times over.

### Dedupe-on-conversion policy (Step 5) — deliberately simple, and said so plainly
On conversion we check for an existing Patient **in the same tenant by exact phone-number match**:
- **Match found** → link the Lead to that Patient (no duplicate created).
- **No match** (or the lead has no phone) → create a new minimal Patient via the registration API.

This is **exact-match only** — no fuzzy matching, no name/DOB heuristics, no MDM-style identity
resolution. It is a **known v1 limitation, not a patient-matching system**: two records for the same
person with different phone numbers (or a typo) will not be merged, and two different people who share a
phone (a family line) could be mis-linked. We accept this for the slice because real identity resolution
is a substantial capability (§19 risk: "Patient identity resolution — dedupe/merge across phone reuse and
family sharing") and belongs with the deferred Patient CRM depth, not the funnel entry point.

## Alternatives Considered

**(a) Lead as its own module/aggregate, one-way `lead → patient` (chosen).**
Keeps Patient ignorant of growth concerns and keeps the dependency arrow pointing the way that matches
reality: the funnel knows about the clinical record it feeds; the clinical record doesn't know or care
where a patient came from. Conversion reuses Patient's public creation API, so there is exactly one place
that creates patients. Cost: an extra module and a real (but one-way, verified) inter-module dependency.

**(b) Lead as a status/lifecycle field on the Patient aggregate (`NEW/CONTACTED/CONVERTED` on Patient).**
Rejected. This **couples a module we are deliberately keeping clinical-minimal to marketing/growth
concerns it should not know about** — lead source, assigned growth staff, follow-up state, campaign
attribution would accrete onto Patient, exactly the scope creep ADR-0001 guards against. It also
mismodels the domain: most leads never become patients (the funnel leaks), so "every patient is a lead
that converted" forces a patient row to exist for non-patients, or overloads Patient with pre-patient
state. The module boundary that `verify()` enforces is the point — (b) erases it. This is the reasoning,
not a preference for more modules.

## Consequences

**Benefits:**
- Patient stays thin and clinical (ADR-0001 upheld); growth concerns live in `lead`.
- One-way `lead → patient` dependency is explicit, verified, and matches the domain's real direction.
- Conversion reuses the single patient-creation path — no duplicated creation logic, and creating a
  patient during conversion still emits `PatientRegistered` (so it's audited by the patient module too).
- The funnel can evolve (scoring, campaigns, comms) without touching Patient.

**Tradeoffs / debt we accept:**
- **Exact-phone dedupe only** — a real limitation (see policy above), consciously taken for v1.
- An extra module and a cross-module call at conversion time; both are within a single transaction, so a
  failed patient creation rolls back the conversion (no orphan lead/patient).
- Conversion concurrency is guarded by an optimistic `@Version` on Lead (reusing ADR-0014's mechanism) so
  two concurrent converts can't create two patients — one wins, the other gets 409.

## Revisit When
- **Patient identity resolution is prioritized** (deferred Patient CRM depth) — replace exact-phone
  dedupe with real matching (phone + name/DOB, fuzzy, merge/MDM). This is the concrete trigger: the
  exact-match policy above is provisional until then.
- Growth gains its own concerns that warrant more than reuse (campaign attribution, lead scoring,
  multi-channel comms) — the `lead` module absorbs them without touching Patient.
- Self-service capture at scale changes who creates leads/patients (patients themselves), changing the
  authorization and dedupe profile.
