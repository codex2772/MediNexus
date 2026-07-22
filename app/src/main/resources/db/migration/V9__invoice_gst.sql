-- GST tax-invoice fields + gap-free numbering (ADR-0017).

-- Per-line tax configuration (configurable, not hardcoded). Consultation defaults to EXEMPT.
ALTER TABLE invoice_line_item ADD COLUMN hsn_sac_code    TEXT;
ALTER TABLE invoice_line_item ADD COLUMN tax_category    TEXT NOT NULL DEFAULT 'EXEMPT';  -- EXEMPT, TAXABLE
ALTER TABLE invoice_line_item ADD COLUMN gst_rate_percent INT NOT NULL DEFAULT 0;

-- Invoice-level tax invoice fields — the legal sequential number and supplier/tax snapshot are set ONLY
-- at ISSUE (ADR-0016 "gate the issue"), never at DRAFT.
ALTER TABLE invoice ADD COLUMN invoice_number       TEXT;   -- assigned at ISSUE; unique per GSTIN per FY
ALTER TABLE invoice ADD COLUMN invoice_seq          BIGINT; -- raw sequence integer (for gap-free proof)
ALTER TABLE invoice ADD COLUMN invoice_date         TIMESTAMPTZ;
ALTER TABLE invoice ADD COLUMN financial_year       TEXT;   -- e.g. 2026-2027
ALTER TABLE invoice ADD COLUMN supplier_gstin       TEXT;   -- snapshot at issue
ALTER TABLE invoice ADD COLUMN supplier_legal_name  TEXT;
ALTER TABLE invoice ADD COLUMN supplier_address     TEXT;
ALTER TABLE invoice ADD COLUMN place_of_supply      TEXT;   -- state code (intra-state, v1)
ALTER TABLE invoice ADD COLUMN cgst_paise           BIGINT NOT NULL DEFAULT 0;
ALTER TABLE invoice ADD COLUMN sgst_paise           BIGINT NOT NULL DEFAULT 0;
ALTER TABLE invoice ADD COLUMN recipient_name       TEXT;   -- snapshot at draft creation (B2C patient)

-- Gap-free sequential numbering counter: per (tenant, facility GSTIN, financial year).
-- NOT a Postgres SEQUENCE (nextval burns numbers on rollback → a real GST gap). Incremented via an
-- atomic locked upsert inside the issue transaction (ADR-0017), so a rolled-back issue reuses the number.
CREATE TABLE invoice_number_counter (
    id             UUID PRIMARY KEY,
    tenant_id      UUID NOT NULL,
    facility_gstin TEXT NOT NULL,
    financial_year TEXT NOT NULL,
    last_number    BIGINT NOT NULL,
    CONSTRAINT uq_invoice_counter UNIQUE (tenant_id, facility_gstin, financial_year)
);

ALTER TABLE invoice_number_counter ENABLE ROW LEVEL SECURITY;
ALTER TABLE invoice_number_counter FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON invoice_number_counter
    USING      (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid);

GRANT SELECT, INSERT, UPDATE, DELETE ON invoice_number_counter TO clinova_app;
