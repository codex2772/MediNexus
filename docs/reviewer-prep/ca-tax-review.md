# CA / Tax Review — GST on Clinova invoices

**Reviewer:** qualified Chartered Accountant / GST consultant
*(one sub-question — bed-day counting & transfer-day policy — also needs hospital-finance / management input)*
**Blocker covered:** A1
**Read time:** ~10 minutes · self-contained (you do not need the software)

---

## What this system is, in one paragraph

Clinova is billing software for Indian multi-specialty clinics. It generates GST tax invoices for four
kinds of charge: **doctor consultations, inpatient bed/room charges, medicines dispensed from the
in-house pharmacy, and diagnostic lab tests.** The software already produces a structurally complete tax
invoice — sequential invoice number per GSTIN per financial year, supplier GSTIN/legal name/address,
per-line HSN/SAC code, taxable value, GST rate, and a CGST + SGST split (intra-state supply only). **What
the software cannot do is decide whether the tax treatment we have entered is correct.** Every HSN/SAC
code, every rate, and every exempt-vs-taxable decision below is a *placeholder we chose as engineers* and
must not be used on a real patient invoice until you have signed it off.

The tax split assumes **intra-state supply** (supplier and patient in the same state), so only **CGST +
SGST** — there is no IGST / inter-state handling yet. Confirm that is acceptable for a single-state clinic.

---

## What we need you to rule on — four service lines

### 1. Doctor consultation — currently **EXEMPT**
- **What we set:** consultation fee (default ₹500) billed as **GST-exempt**, SAC code **`999311`**, rate 0%.
- **Question:** Is a general OPD consultation by a clinical establishment correctly **exempt** under the
  health-care-services exemption (Notification 12/2017-CT(R))? Is **SAC 999311** the right code to record
  for it, or should it be a different SAC (or left blank for an exempt supply)?

### 2. Inpatient bed / room charges — currently **TAXABLE at 12%**
- **What we set:** bed-day charges billed as **taxable**, GST rate **12%**, HSN/SAC **`996311`**. The
  system's illustrative default rates are **General ward ₹2,000/day, ICU ₹8,000/day, Private ₹5,000/day**
  (each clinic will set its own rates; these are just what ships out-of-the-box).
- **Questions:**
  1. Is **12%** the correct rate for room/bed charges, and is **HSN/SAC 996311** correct?
  2. **Room-category threshold:** Indian GST has treated room charges differently by room tariff (e.g. the
     ₹5,000/day non-ICU room threshold). Which of our room categories are taxable, at what rate, and is
     there a **per-day tariff threshold** below which a room is exempt? We currently tax **all** categories
     at 12% — tell us the correct category-by-category treatment.
  3. **ICU** — is ICU treated the same as, or differently from, general/private rooms?

### 3. Pharmacy medicines — currently **TAXABLE**
- **What we set:** each medicine in the pharmacy catalog carries its **own** HSN code, GST rate, and
  taxable flag, entered when the medicine is added to the catalog. They are **taxable by default**. The
  values used in the build so far are illustrative — HSN **`3004`** at **12%**. **There is no single
  system-wide medicine rate**; the tax on each medicine is whatever is entered for that item.
- **Questions:**
  1. What is the correct rule for classifying medicines by **GST slab** (which drug categories are 5% vs
     12% vs 18%)? We need a rule the pharmacy staff can apply per medicine, not one blanket rate.
  2. Are there **life-saving / specified drugs that are exempt or nil-rated**, and how should staff
     identify them?
  3. Is **HSN 3004** the right family for formulations, and when should a different HSN apply?

### 4. Diagnostic lab tests — currently **EXEMPT**
- **What we set:** each lab test in the catalog carries its own tax config, entered when the test is added.
  Diagnostic tests are configured **exempt** (taxable = false, 0%) on the health-care-services exemption.
  As with medicines, this is **per-test catalog data**, not a hardcoded default.
- **Questions:**
  1. Are in-house **diagnostic tests correctly exempt** under Notification 12/2017-CT(R)?
  2. When a test is a **send-out / referred to an external lab**, or a **non-diagnostic service**, does the
     exemption still apply, or does it become taxable? We can configure individual tests as taxable — tell
     us which categories should be.

---

## The bed-day counting rule — a business-policy confirmation (CA + hospital finance)

This is not purely a tax question; it is a **billing-policy** question that causes real patient disputes,
so we isolated it and did **not** silently bake in an answer.

- **How we count bed-days today:** each ward segment of a stay is charged as
  **`max(1, round-up(hours ÷ 24))`** — i.e. any *started* 24-hour period in a ward counts as a full
  bed-day, and a stay shorter than a day counts as one day. A stay that moves General → ICU produces **two
  separately-rated lines** (General days at the General rate + ICU days at the ICU rate), never one blended
  charge.
- **The transfer-day question we need answered:** because each ward segment rounds up on its own, a patient
  **transferred between two wards inside the same 24-hour window** is currently charged **a full bed-day to
  *both* wards** (each ward held the bed that period). The system calls this policy **`CHARGE_BOTH`** and it
  is the live default. Two alternatives are named but deliberately **not yet built**: **apportion** the day
  between the two wards, or **assign the whole transfer day to one** ward (e.g. the last/higher-care ward).
- **Question:** Is charging a full bed-day to both wards on a same-day transfer defensible, or should we
  switch to apportioning it, or assigning it to one ward? This is a one-line configuration change once you
  decide.

---

## Context you should know (tracked as accepted limitations, *not* part of this sign-off)

So you have the full picture, but these are logged separately as known v1 limitations (bucket C in
`../PRE_LAUNCH_BLOCKERS.md`), not things we are asking you to sign off now:

- **GST rounding** is simple integer-paise halving (CGST = tax ÷ 2, SGST = the remainder, so no paise is
  lost); the formal GST rounding rule is not implemented.
- **Recipient (patient) address is not captured** on the invoice. That is fine for small-value **B2C**
  billing but a **B2B invoice, or any invoice over ₹50,000,** legally needs it — flag it if you consider it
  in scope.
- **No PDF/print template** exists yet — the invoice is correct data, not yet a formatted printable.

---

## What we need back from you (the deliverable that closes A1)

A **written, signed sign-off** covering:
1. Consultation — exempt-or-taxable confirmation + correct SAC.
2. Bed/room charges — rate, HSN/SAC, and **room-category-by-category** treatment incl. any tariff threshold.
3. Medicines — the **slab-classification rule** + any exempt/nil-rated drugs + correct HSN family.
4. Lab tests — exemption confirmation + the treatment for **send-outs / non-diagnostic** services.
5. Bed-day counting + **transfer-day policy** decision (`CHARGE_BOTH` / apportion / assign-to-one).
6. Confirmation that **intra-state CGST+SGST only** (no IGST) is acceptable for the launch clinic.

We then replace the placeholder values in the system with your reviewed values and record your sign-off.

---

## What is blocked until you respond

**No real GST tax invoice can be issued to a real patient for *any* of the four service lines until this
sign-off lands.** An issued invoice is a legal document; issuing one with an unreviewed rate or a wrong
exempt/taxable call is a compliance exposure that cannot be undone after the fact. This gates **all
billing** in a pilot — consultation, IPD, pharmacy, and lab alike. It has real calendar lead time; please
treat it as start-now, not start-after-more-software.

---

## Source references (for anyone who wants to trace a claim to the decision)

- Blocker entry: [`../PRE_LAUNCH_BLOCKERS.md` → A1](../PRE_LAUNCH_BLOCKERS.md)
- GST invoice model + "NOT tax advice": [`ADR-0017`](../architecture/adr/0017-gst-tax-invoicing.md)
- Encounter→billing / consultation line: [`ADR-0016`](../architecture/adr/0016-encounter-to-billing-trigger.md)
- IPD bed-day charges, day-counting & transfer policy: [`ADR-0024`](../architecture/adr/0024-ipd-billing-bed-day-charges.md)
- Pharmacy medicine GST/HSN: [`ADR-0025 §5`](../architecture/adr/0025-pharmacy-inventory-dispensing.md)
- Lab test EXEMPT-by-default: [`ADR-0026 §5`](../architecture/adr/0026-lab-orders-results-billing.md)
