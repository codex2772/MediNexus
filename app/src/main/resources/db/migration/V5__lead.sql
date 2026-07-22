-- Lead / Growth slice (ADR-0015). Lead is its own aggregate (not a Patient variant); conversion links
-- to or creates a thin Patient via patient's public API. Same RLS/policy pattern as every module.

CREATE TABLE lead (
    id                     UUID PRIMARY KEY,
    tenant_id              UUID NOT NULL,
    source                 TEXT NOT NULL,        -- REFERRAL, WALK_IN, WEBSITE, CAMPAIGN
    contact_name           TEXT NOT NULL,
    contact_phone          TEXT,
    contact_email          TEXT,
    status                 TEXT NOT NULL,        -- NEW, CONTACTED, QUALIFIED, CONVERTED, LOST
    facility_id            UUID,
    department_id          UUID,
    assigned_staff_user_id UUID,
    converted_patient_id   UUID,
    lost_reason            TEXT,
    version                BIGINT NOT NULL DEFAULT 0,  -- @Version: guards concurrent conversion (ADR-0014 mechanism)
    created_at             TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at             TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Append-only log of manual contact attempts (Step 4 — record, don't integrate messaging).
CREATE TABLE lead_contact_log (
    id            UUID PRIMARY KEY,
    tenant_id     UUID NOT NULL,
    lead_id       UUID NOT NULL,
    channel       TEXT NOT NULL,               -- PHONE, SMS, WHATSAPP, EMAIL, IN_PERSON, OTHER
    note          TEXT,
    staff_user_id UUID,
    contacted_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_lead_tenant ON lead (tenant_id);
CREATE INDEX idx_lead_tenant_status ON lead (tenant_id, status);
CREATE INDEX idx_contact_log_tenant_lead ON lead_contact_log (tenant_id, lead_id);

-- Row-Level Security (ADR-0005) — same fail-closed policy as every tenant-scoped table.
ALTER TABLE lead ENABLE ROW LEVEL SECURITY;
ALTER TABLE lead FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON lead
    USING      (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid);

ALTER TABLE lead_contact_log ENABLE ROW LEVEL SECURITY;
ALTER TABLE lead_contact_log FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON lead_contact_log
    USING      (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid);

GRANT SELECT, INSERT, UPDATE, DELETE ON lead, lead_contact_log TO clinova_app;
