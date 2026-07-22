# Clinical / Regulatory Safety Review — pharmacy dispensing & lab critical results

**Reviewers:**
- **A7:** clinical pharmacologist **+** pharmacy-licensing / NDPS counsel
- **A8:** clinical lead / lab director (escalation-workflow owner)

**Blockers covered:** A7 (drug-safety checking + controlled-substance register), A8 (lab critical-value alerting)
**Read time:** ~10 minutes · self-contained

*These are **patient-safety and regulatory** obligations, not software features. The software builds what
you specify — but it cannot decide the clinical rules. Two of these gaps make v1 unsafe/unlawful for real
use until closed.*

---

## A7 — Pharmacy: no drug-safety checking, no controlled-substance register

### What the pharmacy software does today, in plain language
A pharmacist can maintain a medicine catalog and stock, and **dispense medicines against a doctor's
prescription**: the pharmacist opens the patient's visit, sees that a prescription was written, and records
what they hand over. Stock is decremented safely (it can never go negative), and the dispensed items are
billed. **That is the whole loop — record stock, dispense, bill.**

### The two safety/regulatory capabilities that do **not** exist
1. **No drug-interaction or allergy checking.** The software does **not** read the prescription and does
   **not** check for drug–drug interactions, patient allergies, duplicate therapy, or dose problems. A
   pharmacist dispensing through this system has **no software safety net** — nothing warns them.
2. **No controlled-substance (NDPS "scheduled drug") handling.** There is **no** schedule classification of
   medicines, **no** statutory controlled-substance register, and **no** dispense-limit or
   prescriber-validation controls for scheduled medicines.

(Related, for context: the pharmacy also has **no batch/expiry tracking** — stock is a single quantity per
medicine, so the system cannot stop an expired batch being dispensed or support a recall. That is logged
separately as limitation C12 and is part of why real dispensing is gated, but it is an engineering build,
not something we need you to specify.)

### What we need you to provide

**From the clinical pharmacologist:**
- The **drug-safety rule set** a dispense should be checked against — which interaction/allergy/duplicate/
  dose checks must gate a dispense, and **which drug database/knowledge source** we should use and you will
  sign off as authoritative.
- What the pharmacist should be **blocked** from vs merely **warned** about.

**From pharmacy-licensing / NDPS counsel:**
- The **schedule classification** rules (which drugs are controlled, and at what schedule).
- The **statutory register** requirements (what must be recorded, retained, and how).
- The **dispense-limit / prescriber-validation** controls required for scheduled medicines.

### What is blocked until you respond
**The system is explicitly not safe or lawful for real dispensing** in this state. Dispensing a real drug to
a real patient with no interaction/allergy check is unsafe; dispensing a **scheduled drug** with no register
or controls is **unlawful**. Either these controls are built to your specification and signed off, **or real
(and especially scheduled) dispensing stays disabled.** This is a hard gate the moment a real drug leaves a
real shelf against a real patient.

### Done when
An interaction/allergy check (against a database you have signed off) gates dispensing, **and** a
controlled-substance register + scheduling controls are built and reviewed against NDPS / state pharmacy
rules — or real/scheduled dispensing remains disabled until then. Recorded in writing.

---

## A8 — Lab: critical results are flagged but nobody is alerted

### What the lab software does today, in plain language
A doctor can **order a test**; a lab technician **collects the sample, enters the result, and reports it**.
When entering a result, the technician can mark it **`CRITICAL`** (the flag choices are Normal / Abnormal /
Critical). Results are encrypted and every view of a result is logged. **But marking a result `CRITICAL` is
where it stops.**

### The safety gap
There is **no alerting, acknowledgement, or escalation workflow.** When a result is flagged critical, the
system does **not** notify anyone, does **not** track whether a clinician saw it, and does **not** escalate
if no one responds. **Nothing guarantees a critically abnormal result reaches a clinician who acts on it,
and nothing records that they did.** A critical result that no one is alerted to is a patient-safety gap —
this is the lab analogue of the pharmacy drug-safety gap.

### What we need you to specify
The **closed-loop critical-value workflow**, as clinical rules we can build:
- **Who** is alerted when a result is flagged critical (role/person, ordering clinician, on-call, etc.).
- **How** they are alerted, and through what channel.
- **Within what time** the alert must be acknowledged.
- **What happens on no response** — the escalation path and timeouts.
- **How acknowledgement is recorded** (closed-loop: who acknowledged, when).

### What is blocked until you respond
Until this workflow is built and clinically signed off, **the system must not be relied upon as the
critical-result notification path.** Pilot users must be told explicitly that a `CRITICAL` flag in the
software does **not** notify anyone — a human process must carry critical results until then.

### Done when
A closed-loop critical-value alert-and-acknowledge workflow is built and **clinically signed off** (who is
alerted, how, within what time, and how acknowledgement is recorded). Recorded in writing.

---

## Source references

- Blocker entries: [`../PRE_LAUNCH_BLOCKERS.md` → A7, A8](../PRE_LAUNCH_BLOCKERS.md)
- Pharmacy dispensing loop + the safety/regulatory flag: [`ADR-0025`](../architecture/adr/0025-pharmacy-inventory-dispensing.md)
- Pharmacy stock/no-batch-expiry limitation (context, C12): [`ADR-0025 §1`](../architecture/adr/0025-pharmacy-inventory-dispensing.md)
- Lab order/result lifecycle + critical-value flag + the workflow gap: [`ADR-0026`](../architecture/adr/0026-lab-orders-results-billing.md)
