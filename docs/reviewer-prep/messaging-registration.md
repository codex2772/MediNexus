# Messaging Registration — TRAI DLT (SMS) + Meta WhatsApp templates

**Owner:** telecom / messaging operations (business + ops) — with the BSP / SMS provider
**Blockers covered:** A2 (SMS DLT registration), A3 (WhatsApp/Meta template approval)
**Read time:** ~7 minutes · self-contained

*These are **registration/process tasks**, not legal opinions. They have real external lead time (approvals
take days to weeks) and can start immediately, in parallel with everything else.*

---

## What the system does with messages today, in one paragraph

Clinova can send two kinds of message to patients/leads: a **manual follow-up** to an enquiry, and an
**automated appointment reminder** ahead of a booked slot. Right now it sends them to a **logging stub** —
the software writes "would send this message" to a log and makes **zero real external calls**. No message
has ever actually reached a phone. Before any real message is delivered, the sender identity and the exact
message templates must be **registered and approved** with the Indian telecom/WhatsApp gatekeepers. That is
what these two tasks are. (Wiring the real message provider is a separate small engineering task, tracked as
B7 — it is blocked on these registrations anyway.)

**The two message templates that exist in the software today are illustrative English text** and will need
to be reconciled to whatever is registered/approved:

| Template | Current illustrative text |
|----------|---------------------------|
| Enquiry follow-up | "Hi {name}, following up on your enquiry with our clinic. Reply to this message to book a visit." |
| Appointment reminder | "Hi {name}, a reminder of your appointment on {date/time}. Please arrive 10 minutes early." |

The `{name}` / `{date/time}` are variable slots. The registered template must keep the same variable
structure so the software can fill them in.

---

## A2 — TRAI DLT registration (SMS)

**What it is:** every SMS sender header and **every** content template must be registered on the TRAI DLT
(Distributed Ledger Technology) platform before Indian operators will deliver the SMS. Unregistered
templates are blocked at the operator.

**What we need done:**
1. Register the **principal entity** (the clinic business) on DLT.
2. Register the **sender ID / header**.
3. Register **each content template** — at minimum the two above (follow-up + reminder) — with the variable
   placeholders, in the transactional/service category appropriate to each (a reminder is transactional; an
   enquiry follow-up may be treated as promotional — confirm the category and any send-window rules with the
   provider).
4. Give us back the **approved template text and template/DLT IDs** so we can make the software's template
   strings match exactly.

**Done when:** principal entity + header + each template are DLT-registered and approved, and the approved
text + IDs are recorded so the code strings can be reconciled to them.

---

## A3 — Meta WhatsApp Business template approval

**What it is:** business-initiated WhatsApp messages (a reminder we send first, not a reply inside an open
chat) require **Meta-approved message templates**, submitted through a **BSP** (Business Solution Provider).
There are also session-message vs template-message rules to observe.

**What we need done:**
1. Set up **WhatsApp Business** + a **BSP** account.
2. Submit **each business-initiated template** (the reminder, and the follow-up if sent via WhatsApp) for
   **Meta approval**, matching the variable structure above.
3. Confirm the **session-vs-template** rules with the BSP (when a free-form reply is allowed vs when an
   approved template is mandatory).
4. Give us back the **approved template names/IDs**.

**Done when:** WhatsApp Business + BSP are set up, each business-initiated template is Meta-approved, and the
approved names/IDs are recorded.

---

## What is blocked until these are done

**No real SMS or WhatsApp message can be delivered to a real patient until the relevant registration is
approved** — regardless of whether the software is correct. This gates the entire **Follow-up leg** of the
product (reminders, enquiry follow-ups) in a pilot. Because approvals sit with external parties and take
calendar time, **start these now.**

---

## Source references

- Blocker entries: [`../PRE_LAUNCH_BLOCKERS.md` → A2, A3](../PRE_LAUNCH_BLOCKERS.md) (and B7 for wiring the real provider)
- Communication design, provider stub, and the registration gate: [`ADR-0018 §1, §2`](../architecture/adr/0018-communication-sms-whatsapp.md)
- Architecture context: [`../architecture/README.md` §8.4](../architecture/README.md)
