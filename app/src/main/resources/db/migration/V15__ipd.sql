-- IPD / bed management (ADR-0023). The first module modelling continuous occupancy over time:
-- current-state Bed + append-only BedAssignment history. Same fail-closed RLS pattern as every module.

CREATE TABLE ward (
    id            UUID PRIMARY KEY,
    tenant_id     UUID NOT NULL,
    facility_id   UUID NOT NULL,
    department_id UUID,
    name          TEXT NOT NULL,
    ward_type     TEXT NOT NULL,            -- GENERAL, ICU, PRIVATE
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE bed (
    id          UUID PRIMARY KEY,
    tenant_id   UUID NOT NULL,
    ward_id     UUID NOT NULL,
    facility_id UUID NOT NULL,              -- denormalized from ward (a bed never moves wards) for ABAC
    identifier  TEXT NOT NULL,
    state       TEXT NOT NULL,              -- VACANT, OCCUPIED
    version     BIGINT NOT NULL DEFAULT 0,  -- @Version: the double-occupancy guard (ADR-0023 §2 / ADR-0014)
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE admission (
    id                        UUID PRIMARY KEY,
    tenant_id                 UUID NOT NULL,
    patient_id                UUID NOT NULL,
    admitting_doctor_user_id  UUID NOT NULL,
    facility_id               UUID NOT NULL,
    current_bed_id            UUID,                  -- active bed; NULL once discharged
    admission_reason          TEXT,                  -- clinical free-text: ENCRYPTED at rest (ADR-0020)
    status                    TEXT NOT NULL,         -- ADMITTED, DISCHARGED
    admitted_at               TIMESTAMPTZ NOT NULL,
    discharged_at             TIMESTAMPTZ,
    version                   BIGINT NOT NULL DEFAULT 0,  -- @Version: ADMITTED->DISCHARGED lifecycle
    created_at                TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE bed_assignment (
    id            UUID PRIMARY KEY,
    tenant_id     UUID NOT NULL,
    admission_id  UUID NOT NULL,
    bed_id        UUID NOT NULL,
    from_ts       TIMESTAMPTZ NOT NULL,
    to_ts         TIMESTAMPTZ                        -- NULL = the active/current assignment
);

CREATE INDEX idx_ward_tenant ON ward (tenant_id, facility_id);
CREATE INDEX idx_bed_tenant ON bed (tenant_id, ward_id);
CREATE INDEX idx_admission_tenant ON admission (tenant_id, status);
CREATE INDEX idx_bed_assignment_admission ON bed_assignment (tenant_id, admission_id);

-- The structural double-occupancy backstop (ADR-0023 §2): at most one OPEN assignment per bed.
CREATE UNIQUE INDEX uq_bed_active_assignment ON bed_assignment (tenant_id, bed_id) WHERE to_ts IS NULL;

-- Row-Level Security (ADR-0005) — same fail-closed policy as every tenant-scoped table.
ALTER TABLE ward           ENABLE ROW LEVEL SECURITY;  ALTER TABLE ward           FORCE ROW LEVEL SECURITY;
ALTER TABLE bed            ENABLE ROW LEVEL SECURITY;  ALTER TABLE bed            FORCE ROW LEVEL SECURITY;
ALTER TABLE admission      ENABLE ROW LEVEL SECURITY;  ALTER TABLE admission      FORCE ROW LEVEL SECURITY;
ALTER TABLE bed_assignment ENABLE ROW LEVEL SECURITY;  ALTER TABLE bed_assignment FORCE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation ON ward
    USING (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid);
CREATE POLICY tenant_isolation ON bed
    USING (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid);
CREATE POLICY tenant_isolation ON admission
    USING (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid);
CREATE POLICY tenant_isolation ON bed_assignment
    USING (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid);

GRANT SELECT, INSERT, UPDATE, DELETE ON ward, bed, admission, bed_assignment TO clinova_app;
