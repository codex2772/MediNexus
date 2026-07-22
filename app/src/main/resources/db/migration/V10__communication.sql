-- Communication slice (ADR-0018). First real outbound channel: SMS/WhatsApp, sent manually
-- (Lead follow-up) and automatically (appointment reminders). Same fail-closed RLS pattern as
-- every tenant-scoped table. The default provider is a logging stub — no external calls (ADR-0018 §1).

CREATE TABLE message_request (
    id                   UUID PRIMARY KEY,
    tenant_id            UUID NOT NULL,
    facility_id          UUID,
    recipient_type       TEXT NOT NULL,            -- LEAD, PATIENT
    recipient_id         UUID NOT NULL,
    recipient_phone      TEXT,                     -- snapshot of the number sent to
    channel              TEXT NOT NULL,            -- SMS, WHATSAPP
    template_key         TEXT NOT NULL,            -- MessageTemplate enum name (must match a DLT-registered template pre-launch)
    rendered_content     TEXT NOT NULL,
    status               TEXT NOT NULL,            -- QUEUED, SENT, FAILED
    trigger_type         TEXT NOT NULL,            -- MANUAL, APPOINTMENT_REMINDER
    appointment_id       UUID,                     -- set only for reminders (idempotency key part)
    reminder_type        TEXT,                     -- set only for reminders (idempotency key part)
    lead_contact_log_id  UUID,                     -- manual follow-up reuses lead_contact_log (ADR-0018 §, ADR-0015)
    provider_ref         TEXT,                     -- external message id, when a real provider returns one
    failure_reason       TEXT,
    created_at           TIMESTAMPTZ NOT NULL DEFAULT now(),
    sent_at              TIMESTAMPTZ
);

-- Idempotency spine (ADR-0018 §6, same principle as ADR-0014/0017): the DB rejects the second writer.
-- Reminders carry (appointment_id, reminder_type); the unique key makes a duplicate reminder insert fail.
-- Manual sends carry NULLs here — Postgres treats NULL-bearing unique keys as distinct, so many manual
-- messages to the same recipient never collide.
ALTER TABLE message_request
    ADD CONSTRAINT uq_message_reminder UNIQUE (tenant_id, appointment_id, reminder_type);

CREATE INDEX idx_message_tenant ON message_request (tenant_id);
CREATE INDEX idx_message_tenant_status ON message_request (tenant_id, status);

ALTER TABLE message_request ENABLE ROW LEVEL SECURITY;
ALTER TABLE message_request FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON message_request
    USING      (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid);

GRANT SELECT, INSERT, UPDATE, DELETE ON message_request TO clinova_app;

-- DPDP consent v1 (ADR-0018 §3): minimal opt-out flag, checked before every send. Placeholder for a
-- future Consent Management context — NOT full DPDP. Lives on the already-RLS-protected lead/patient rows.
ALTER TABLE lead    ADD COLUMN do_not_contact BOOLEAN NOT NULL DEFAULT false;
ALTER TABLE patient ADD COLUMN do_not_contact BOOLEAN NOT NULL DEFAULT false;
