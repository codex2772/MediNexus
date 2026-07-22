-- Pharmacy (ADR-0025): medicine catalog, on-hand stock, dispensing against a prescription, and stock-in.
-- Dispensed medicines become TAXABLE charge lines on the EXISTING invoice — an invoice now originates from an
-- encounter (OPD), an admission (IPD, ADR-0024), OR a dispense (pharmacy). Same fail-closed RLS as every module.

-- Tenant-level product catalog (NOT patient PII). GST rate/HSN/category are CA-review PLACEHOLDERS (blocker A1).
CREATE TABLE medicine (
    id               UUID PRIMARY KEY,
    tenant_id        UUID NOT NULL,
    name             TEXT NOT NULL,
    form             TEXT,                    -- tablet, syrup, injection, ...
    strength         TEXT,                    -- "500 mg", "5 mg/ml", ...
    hsn_sac_code     TEXT,                    -- PLACEHOLDER pending CA review (ADR-0017)
    gst_rate_percent INT NOT NULL,            -- PLACEHOLDER pending CA review
    taxable          BOOLEAN NOT NULL,        -- medicines TAXABLE by default (vs EXEMPT consultation)
    unit_price_paise BIGINT NOT NULL,         -- money is integer paise
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- On-hand quantity per (medicine, facility). Single quantity — batches/expiry deferred (ADR-0025 §1).
CREATE TABLE stock (
    id           UUID PRIMARY KEY,
    tenant_id    UUID NOT NULL,
    facility_id  UUID NOT NULL,
    medicine_id  UUID NOT NULL,
    quantity     INT NOT NULL CHECK (quantity >= 0),   -- STRUCTURAL backstop: negative stock is impossible
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- One stock row per (facility, medicine) — this is also the ON CONFLICT target for the stock-in upsert
-- (ADR-0025 §2). The pair {conditional decrement, CHECK(quantity>=0)} is the overselling guard.
ALTER TABLE stock ADD CONSTRAINT uq_stock_medicine_facility UNIQUE (tenant_id, facility_id, medicine_id);

-- A dispensing transaction: medicines dispensed against a prescription. References the Encounter (the Rx is
-- free-text on the encounter, ADR-0016/0020) — NOT copied here. Append-only lines in dispense_record.
CREATE TABLE dispense (
    id            UUID PRIMARY KEY,
    tenant_id     UUID NOT NULL,
    facility_id   UUID NOT NULL,
    encounter_id  UUID NOT NULL,               -- reference to the prescription's encounter (no clinical text)
    patient_id    UUID NOT NULL,
    dispensed_by  UUID,                         -- the pharmacist (actor)
    dispensed_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Append-only dispensed line; pricing/GST snapshotted at dispense (billing reads these, no re-lookup).
CREATE TABLE dispense_record (
    id               UUID PRIMARY KEY,
    tenant_id        UUID NOT NULL,
    dispense_id      UUID NOT NULL,
    medicine_id      UUID NOT NULL,
    quantity         INT NOT NULL,
    unit_price_paise BIGINT NOT NULL,
    line_description TEXT NOT NULL,             -- catalog "name strength form" — NOT patient PII
    hsn_sac_code     TEXT,
    gst_rate_percent INT NOT NULL,
    taxable          BOOLEAN NOT NULL,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Append-only stock-in. A simple recorded event — supplier/PO/procurement is a deferred seam (ADR-0025 §7).
CREATE TABLE stock_receipt (
    id           UUID PRIMARY KEY,
    tenant_id    UUID NOT NULL,
    facility_id  UUID NOT NULL,
    medicine_id  UUID NOT NULL,
    quantity     INT NOT NULL,
    received_by  UUID,
    received_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_medicine_tenant ON medicine (tenant_id);
CREATE INDEX idx_dispense_tenant ON dispense (tenant_id, encounter_id);
CREATE INDEX idx_dispense_record_dispense ON dispense_record (tenant_id, dispense_id);
CREATE INDEX idx_stock_receipt_tenant ON stock_receipt (tenant_id, facility_id, medicine_id);

-- Row-Level Security (ADR-0005) — same fail-closed policy as every tenant-scoped table.
ALTER TABLE medicine        ENABLE ROW LEVEL SECURITY;  ALTER TABLE medicine        FORCE ROW LEVEL SECURITY;
ALTER TABLE stock           ENABLE ROW LEVEL SECURITY;  ALTER TABLE stock           FORCE ROW LEVEL SECURITY;
ALTER TABLE dispense        ENABLE ROW LEVEL SECURITY;  ALTER TABLE dispense        FORCE ROW LEVEL SECURITY;
ALTER TABLE dispense_record ENABLE ROW LEVEL SECURITY;  ALTER TABLE dispense_record FORCE ROW LEVEL SECURITY;
ALTER TABLE stock_receipt   ENABLE ROW LEVEL SECURITY;  ALTER TABLE stock_receipt   FORCE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation ON medicine
    USING (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid);
CREATE POLICY tenant_isolation ON stock
    USING (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid);
CREATE POLICY tenant_isolation ON dispense
    USING (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid);
CREATE POLICY tenant_isolation ON dispense_record
    USING (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid);
CREATE POLICY tenant_isolation ON stock_receipt
    USING (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid);

GRANT SELECT, INSERT, UPDATE, DELETE ON medicine, stock, dispense, dispense_record, stock_receipt TO clinova_app;

-- An invoice can now originate from a dispense too (ADR-0025 §4). Idempotency: exactly one pharmacy invoice
-- per dispense — the DB rejects the second writer, so a redelivered/retried dispense event can't double-bill.
ALTER TABLE invoice ADD COLUMN dispense_id UUID;
CREATE UNIQUE INDEX uq_invoice_dispense ON invoice (tenant_id, dispense_id) WHERE dispense_id IS NOT NULL;
