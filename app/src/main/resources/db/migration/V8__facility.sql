-- Facility registry with GST registration (ADR-0017). GST is state-wise → GSTIN lives at facility level.
-- Facility ids match the UUIDs already used as scoping columns elsewhere. Tenant-scoped, RLS-protected.

CREATE TABLE facility (
    id           UUID PRIMARY KEY,
    tenant_id    UUID NOT NULL,
    name         TEXT NOT NULL,
    gstin        TEXT,                     -- 15-char GST registration; null until registered
    legal_name   TEXT,
    address_line TEXT,
    state_code   TEXT,                     -- GST state code / place of supply (intra-state, v1)
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_facility_tenant ON facility (tenant_id);

ALTER TABLE facility ENABLE ROW LEVEL SECURITY;
ALTER TABLE facility FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON facility
    USING      (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid);

GRANT SELECT, INSERT, UPDATE, DELETE ON facility TO clinova_app;
