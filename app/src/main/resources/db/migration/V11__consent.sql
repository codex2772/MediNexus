-- Consent Management (ADR-0019). Replaces the do_not_contact placeholder (ADR-0018 §3) with real
-- purpose-based, append-only consent records. Same fail-closed RLS pattern as every tenant-scoped table.

CREATE TABLE consent_record (
    id                   UUID PRIMARY KEY,
    tenant_id            UUID NOT NULL,
    subject_type         TEXT NOT NULL,            -- LEAD, PATIENT
    subject_id           UUID NOT NULL,
    purpose              TEXT NOT NULL,            -- MARKETING_COMMUNICATION, TREATMENT_COMMUNICATION
    status               TEXT NOT NULL,            -- GRANTED, WITHDRAWN
    captured_via         TEXT NOT NULL,            -- RECEPTION_VERBAL, DIGITAL_FORM, WHATSAPP_OPT_IN, MIGRATED_LEGACY
    captured_by_user_id  UUID,                     -- staff member; NULL for migrated-legacy records
    notice_version       TEXT NOT NULL,            -- which notice text was in effect (a tag, not managed content)
    captured_at          TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_consent_tenant ON consent_record (tenant_id);
-- Effective status = latest record per (subject, purpose); index the derivation query (ADR-0019).
CREATE INDEX idx_consent_latest ON consent_record (tenant_id, subject_type, subject_id, purpose, captured_at DESC);

ALTER TABLE consent_record ENABLE ROW LEVEL SECURITY;
ALTER TABLE consent_record FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON consent_record
    USING      (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid);

GRANT SELECT, INSERT, UPDATE, DELETE ON consent_record TO clinova_app;

-- Data migration (ADR-0019 Step 5): preserve existing opt-outs so behaviour doesn't silently change.
-- do_not_contact was a blunt MARKETING suppression → a WITHDRAWN MARKETING_COMMUNICATION record, tagged
-- MIGRATED_LEGACY so it is distinguishable from a real capture. Runs once, atomically, before the column
-- is dropped — the reason we do this in Flyway SQL rather than app-startup reconciliation: it is a single,
-- transactional, run-exactly-once step with no app-timing ambiguity and no window of two sources of truth.
INSERT INTO consent_record (id, tenant_id, subject_type, subject_id, purpose, status, captured_via,
                            captured_by_user_id, notice_version, captured_at)
SELECT gen_random_uuid(), tenant_id, 'LEAD', id, 'MARKETING_COMMUNICATION', 'WITHDRAWN', 'MIGRATED_LEGACY',
       NULL, 'migrated-legacy', now()
FROM lead WHERE do_not_contact = true;

INSERT INTO consent_record (id, tenant_id, subject_type, subject_id, purpose, status, captured_via,
                            captured_by_user_id, notice_version, captured_at)
SELECT gen_random_uuid(), tenant_id, 'PATIENT', id, 'MARKETING_COMMUNICATION', 'WITHDRAWN', 'MIGRATED_LEGACY',
       NULL, 'migrated-legacy', now()
FROM patient WHERE do_not_contact = true;

-- Remove the placeholder entirely — single source of truth is now consent_record (ADR-0019 Step 5).
ALTER TABLE lead    DROP COLUMN do_not_contact;
ALTER TABLE patient DROP COLUMN do_not_contact;
