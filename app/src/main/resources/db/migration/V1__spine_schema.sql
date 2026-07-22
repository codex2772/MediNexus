-- Clinova platform spine schema (ADR-0004/0005/0006).
-- Runs as the OWNER/superuser via Flyway. The app connects as the least-privilege role clinova_app,
-- which is created by an init script BEFORE the app starts (docker/initdb + Testcontainers initScript).

-- ========================================================================
-- Domain tables
-- ========================================================================

-- Tenant root — NOT under RLS (it is the root above tenancy).
CREATE TABLE organization (
    id         UUID PRIMARY KEY,
    name       TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE app_user (
    id            UUID PRIMARY KEY,
    tenant_id     UUID NOT NULL,
    facility_id   UUID,
    department_id UUID,
    email         TEXT NOT NULL,
    display_name  TEXT NOT NULL,
    role          TEXT NOT NULL,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_app_user_email UNIQUE (tenant_id, email)
);

CREATE TABLE patient (
    id            UUID PRIMARY KEY,
    tenant_id     UUID NOT NULL,
    mrn           TEXT NOT NULL,
    full_name     TEXT NOT NULL,
    phone         TEXT,
    gender        TEXT,
    date_of_birth DATE,
    facility_id   UUID,
    created_via   TEXT NOT NULL,
    status        TEXT NOT NULL,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_patient_mrn UNIQUE (tenant_id, mrn)
);

CREATE TABLE audit_log (
    id          UUID PRIMARY KEY,
    tenant_id   UUID NOT NULL,
    actor_id    UUID,
    action      TEXT NOT NULL,
    entity_type TEXT NOT NULL,
    entity_id   UUID NOT NULL,
    new_state   JSONB,
    occurred_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX idx_app_user_tenant ON app_user (tenant_id);
CREATE INDEX idx_patient_tenant  ON patient (tenant_id);
CREATE INDEX idx_audit_tenant    ON audit_log (tenant_id);
CREATE INDEX idx_audit_entity    ON audit_log (tenant_id, entity_id);

-- ========================================================================
-- Spring Modulith event publication registry (transactional outbox).
-- Framework infra, NOT tenant-scoped (envelope carries tenantId). ADR-0006.
-- DDL mirrors spring-modulith-events-jdbc schema-postgresql.sql for the version pinned in
-- gradle/libs.versions.toml; RE-SYNC THIS if you upgrade Spring Modulith.
-- ========================================================================
CREATE TABLE event_publication (
    id               UUID NOT NULL,
    listener_id      TEXT NOT NULL,
    event_type       TEXT NOT NULL,
    serialized_event TEXT NOT NULL,
    publication_date TIMESTAMP WITH TIME ZONE NOT NULL,
    completion_date  TIMESTAMP WITH TIME ZONE,
    PRIMARY KEY (id)
);
CREATE INDEX event_publication_serialized_event_hash_idx
    ON event_publication USING hash (serialized_event);
CREATE INDEX event_publication_by_completion_date_idx
    ON event_publication (completion_date);

-- ========================================================================
-- Row-Level Security (ADR-0005 / §6.3).
-- Fail-closed: an unset/empty app.current_tenant matches NO rows.
-- FORCE so even a table owner is subject to the policy (defense in depth; the app role is a
-- non-superuser non-owner and is always subject regardless).
-- ========================================================================

ALTER TABLE app_user ENABLE ROW LEVEL SECURITY;
ALTER TABLE app_user FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON app_user
    USING      (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid);

ALTER TABLE patient ENABLE ROW LEVEL SECURITY;
ALTER TABLE patient FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON patient
    USING      (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid);

ALTER TABLE audit_log ENABLE ROW LEVEL SECURITY;
ALTER TABLE audit_log FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON audit_log
    USING      (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid);

-- ========================================================================
-- Least-privilege grants to the app role (created by the DB init script).
-- No CREATE/DDL, no ownership -> cannot BYPASSRLS.
-- ========================================================================
GRANT USAGE ON SCHEMA public TO clinova_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON
    organization, app_user, patient, audit_log, event_publication
    TO clinova_app;
