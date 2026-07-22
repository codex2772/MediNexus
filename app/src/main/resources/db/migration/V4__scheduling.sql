-- Scheduling slice (ADR-0014). Provider references the iam user by id (no FK across modules);
-- the slot is a single stateful aggregate; booking is a versioned compare-and-set.

CREATE TABLE schedule_provider (
    id                  UUID PRIMARY KEY,
    tenant_id           UUID NOT NULL,
    provider_user_id    UUID NOT NULL,        -- references iam app_user.id (by id only)
    specialty           TEXT,
    default_slot_minutes INT  NOT NULL DEFAULT 15,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_schedule_provider UNIQUE (tenant_id, provider_user_id)
);

CREATE TABLE appointment_slot (
    id               UUID PRIMARY KEY,
    tenant_id        UUID NOT NULL,
    provider_user_id UUID NOT NULL,
    facility_id      UUID NOT NULL,
    department_id    UUID,
    start_at         TIMESTAMPTZ NOT NULL,
    end_at           TIMESTAMPTZ NOT NULL,
    state            TEXT NOT NULL,           -- OPEN, BOOKED
    patient_id       UUID,                    -- set when BOOKED
    booked_by        UUID,                    -- staff user who performed the booking
    booked_via       TEXT,                    -- STAFF_ON_BEHALF, SELF_SERVICE
    booked_at        TIMESTAMPTZ,
    version          BIGINT NOT NULL DEFAULT 0, -- @Version optimistic lock (ADR-0014)
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    -- Availability integrity: one slot per provider per start instant. (Booking races are handled by
    -- the version-guarded compare-and-set, not by this constraint — see ADR-0014.)
    CONSTRAINT uq_slot_provider_start UNIQUE (tenant_id, provider_user_id, start_at)
);

CREATE INDEX idx_schedule_provider_tenant ON schedule_provider (tenant_id);
CREATE INDEX idx_slot_tenant ON appointment_slot (tenant_id);
CREATE INDEX idx_slot_provider ON appointment_slot (tenant_id, provider_user_id, start_at);

-- Row-Level Security (ADR-0005) — same fail-closed policy as every tenant-scoped table.
ALTER TABLE schedule_provider ENABLE ROW LEVEL SECURITY;
ALTER TABLE schedule_provider FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON schedule_provider
    USING      (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid);

ALTER TABLE appointment_slot ENABLE ROW LEVEL SECURITY;
ALTER TABLE appointment_slot FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON appointment_slot
    USING      (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid);

GRANT SELECT, INSERT, UPDATE, DELETE ON schedule_provider, appointment_slot TO clinova_app;
