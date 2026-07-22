-- IPD billing (ADR-0024): inpatient stays become bed-day charges on the EXISTING invoice. An invoice now
-- originates from an encounter (OPD) OR an admission (IPD). Bed-day rates are data (bed_day_tariff), and
-- bed charges are the first TAXABLE line items (vs the EXEMPT consultation) — exercising ADR-0017's GST split.

ALTER TABLE invoice ADD COLUMN admission_id UUID;

-- Idempotency (ADR-0024 §6): exactly one inpatient invoice per admission — the DB rejects the second writer,
-- so a redelivered/retried discharge (Modulith at-least-once) can't double-bill.
CREATE UNIQUE INDEX uq_invoice_admission ON invoice (tenant_id, admission_id) WHERE admission_id IS NOT NULL;

CREATE TABLE bed_day_tariff (
    id               UUID PRIMARY KEY,
    tenant_id        UUID NOT NULL,
    facility_id      UUID NOT NULL,
    ward_type        TEXT NOT NULL,           -- GENERAL, ICU, PRIVATE (ADR-0023)
    rate_paise       BIGINT NOT NULL,
    hsn_sac_code     TEXT,                    -- PLACEHOLDER pending CA review (ADR-0017/0024)
    tax_category     TEXT NOT NULL,           -- TAXABLE (bed charges) / EXEMPT — CA-configurable per ward type
    gst_rate_percent INT NOT NULL,            -- PLACEHOLDER pending CA review
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- One rate per (facility, ward-type).
CREATE UNIQUE INDEX uq_bed_day_tariff ON bed_day_tariff (tenant_id, facility_id, ward_type);

ALTER TABLE bed_day_tariff ENABLE ROW LEVEL SECURITY;
ALTER TABLE bed_day_tariff FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON bed_day_tariff
    USING      (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid);

GRANT SELECT, INSERT, UPDATE, DELETE ON bed_day_tariff TO clinova_app;
