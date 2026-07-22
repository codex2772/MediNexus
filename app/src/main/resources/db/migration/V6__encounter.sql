-- Encounter slice (ADR-0016). Minimal clinical record (ADR-0001): simple vitals, free-text notes,
-- a simple diagnosis code, free-text prescription. No device/pharmacy/terminology integration.
-- COMPLETED encounters are immutable (no update endpoint) — clinical-record integrity.

CREATE TABLE encounter (
    id               UUID PRIMARY KEY,
    tenant_id        UUID NOT NULL,
    patient_id       UUID NOT NULL,
    provider_user_id UUID NOT NULL,           -- the doctor (iam user id)
    facility_id      UUID NOT NULL,
    department_id    UUID,
    appointment_id   UUID,                    -- NULLABLE: booked visit or walk-in (same entry point)
    height_cm        NUMERIC,
    weight_kg        NUMERIC,
    bp_systolic      INT,
    bp_diastolic     INT,
    temperature_c    NUMERIC,
    clinical_notes   TEXT,
    diagnosis_code   TEXT,                     -- simple code string; no terminology validation (deferred)
    prescription     TEXT,                     -- free-text list; no pharmacy/inventory integration (deferred)
    status           TEXT NOT NULL,            -- DRAFT, COMPLETED
    completed_at     TIMESTAMPTZ,
    version          BIGINT NOT NULL DEFAULT 0, -- @Version: guards concurrent completion
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_encounter_tenant ON encounter (tenant_id);
CREATE INDEX idx_encounter_patient ON encounter (tenant_id, patient_id);

ALTER TABLE encounter ENABLE ROW LEVEL SECURITY;
ALTER TABLE encounter FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON encounter
    USING      (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid);

GRANT SELECT, INSERT, UPDATE, DELETE ON encounter TO clinova_app;
