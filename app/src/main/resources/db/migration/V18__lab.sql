-- Lab (ADR-0026): orderable-test catalog, orders raised from an encounter, results (ENCRYPTED), and orders
-- becoming billable charges. An invoice now originates from an encounter (OPD), an admission (IPD, ADR-0024),
-- a dispense (pharmacy, ADR-0025), OR a lab order. Same fail-closed RLS as every module. Diagnostic services
-- are EXEMPT by default (ADR-0026 §5) — the contrast with TAXABLE medicines/bed charges.

-- Tenant-level orderable-test catalog (NOT patient PII). GST rate/HSN/category are CA-review placeholders (A1).
CREATE TABLE lab_test (
    id               UUID PRIMARY KEY,
    tenant_id        UUID NOT NULL,
    name             TEXT NOT NULL,
    specimen_type    TEXT,                    -- blood, urine, swab, ...
    hsn_sac_code     TEXT,                    -- PLACEHOLDER pending CA review (ADR-0017)
    gst_rate_percent INT NOT NULL,            -- PLACEHOLDER (diagnostic services usually EXEMPT → 0)
    taxable          BOOLEAN NOT NULL,        -- EXEMPT by default (false) — health-care diagnostic exemption
    unit_price_paise BIGINT NOT NULL,         -- money is integer paise
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- A lab order: current-state status + append-only result history. References the encounter (no clinical copy).
CREATE TABLE lab_order (
    id                        UUID PRIMARY KEY,
    tenant_id                 UUID NOT NULL,
    facility_id               UUID NOT NULL,
    encounter_id              UUID NOT NULL,           -- reference to the ordering encounter (no clinical text)
    patient_id                UUID NOT NULL,
    ordering_doctor_user_id   UUID NOT NULL,           -- the ordering clinician (actor)
    status                    TEXT NOT NULL,           -- ORDERED, COLLECTED, RESULTED, REPORTED, CANCELLED
    ordered_at                TIMESTAMPTZ NOT NULL,
    collected_at              TIMESTAMPTZ,
    resulted_at               TIMESTAMPTZ,
    reported_at               TIMESTAMPTZ,
    cancelled_at              TIMESTAMPTZ,
    version                   BIGINT NOT NULL DEFAULT 0,  -- @Version: single-winner status transitions (ADR-0026 §1)
    created_at                TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Append-only ordered-test line; pricing/GST snapshotted at order (billing reads these, no re-lookup).
CREATE TABLE lab_order_item (
    id               UUID PRIMARY KEY,
    tenant_id        UUID NOT NULL,
    order_id         UUID NOT NULL,
    test_id          UUID NOT NULL,
    line_description TEXT NOT NULL,           -- catalog test name — NOT patient data
    unit_price_paise BIGINT NOT NULL,
    hsn_sac_code     TEXT,
    gst_rate_percent INT NOT NULL,
    taxable          BOOLEAN NOT NULL,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Append-only result. result_value + interpretation are the patient's findings → ENCRYPTED at rest (ADR-0020),
-- stored as ciphertext TEXT (enc:<keyId>:...). A correction is a NEW row (is_amendment = true), never an edit.
CREATE TABLE lab_result (
    id               UUID PRIMARY KEY,
    tenant_id        UUID NOT NULL,
    order_id         UUID NOT NULL,
    test_id          UUID NOT NULL,
    result_value     TEXT NOT NULL,           -- ENCRYPTED (ADR-0020) — most sensitive clinical data
    unit             TEXT,                    -- property of the test (plaintext)
    reference_range  TEXT,                    -- property of the test (plaintext)
    abnormal_flag    TEXT NOT NULL,           -- NORMAL/ABNORMAL/CRITICAL — coarse operational signal (plaintext, flagged)
    interpretation   TEXT,                    -- ENCRYPTED (ADR-0020) — free-text clinical interpretation
    is_amendment     BOOLEAN NOT NULL DEFAULT false,
    entered_by       UUID,
    resulted_at      TIMESTAMPTZ NOT NULL,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_lab_test_tenant ON lab_test (tenant_id);
CREATE INDEX idx_lab_order_tenant ON lab_order (tenant_id, encounter_id);
CREATE INDEX idx_lab_order_item_order ON lab_order_item (tenant_id, order_id);
CREATE INDEX idx_lab_result_order ON lab_result (tenant_id, order_id);

-- Row-Level Security (ADR-0005) — same fail-closed policy as every tenant-scoped table.
ALTER TABLE lab_test       ENABLE ROW LEVEL SECURITY;  ALTER TABLE lab_test       FORCE ROW LEVEL SECURITY;
ALTER TABLE lab_order      ENABLE ROW LEVEL SECURITY;  ALTER TABLE lab_order      FORCE ROW LEVEL SECURITY;
ALTER TABLE lab_order_item ENABLE ROW LEVEL SECURITY;  ALTER TABLE lab_order_item FORCE ROW LEVEL SECURITY;
ALTER TABLE lab_result     ENABLE ROW LEVEL SECURITY;  ALTER TABLE lab_result     FORCE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation ON lab_test
    USING (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid);
CREATE POLICY tenant_isolation ON lab_order
    USING (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid);
CREATE POLICY tenant_isolation ON lab_order_item
    USING (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid);
CREATE POLICY tenant_isolation ON lab_result
    USING (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid);

GRANT SELECT, INSERT, UPDATE, DELETE ON lab_test, lab_order, lab_order_item, lab_result TO clinova_app;

-- An invoice can now originate from a lab order too (ADR-0026 §4). Idempotency: exactly one lab invoice per
-- order — the DB rejects the second writer, so a redelivered/retried order event can't double-bill.
ALTER TABLE invoice ADD COLUMN lab_order_id UUID;
CREATE UNIQUE INDEX uq_invoice_lab_order ON invoice (tenant_id, lab_order_id) WHERE lab_order_id IS NOT NULL;
