-- Billing slice (ADR-0016). Money is integer minor units (paise) — no floating point.
-- Stored invoice status is the human lifecycle {DRAFT, ISSUED, CANCELLED}; the payment state
-- {UNPAID, PARTIALLY_PAID, PAID} is DERIVED at read time from the sum of immutable payment rows
-- (append-only, no lock to record a payment). See ADR-0016.
-- NOTE: no GST/tax lines or GST-compliant formatting — a pre-launch blocker, not a nicety (ADR-0016).

CREATE TABLE invoice (
    id           UUID PRIMARY KEY,
    tenant_id    UUID NOT NULL,
    patient_id   UUID NOT NULL,
    facility_id  UUID NOT NULL,
    encounter_id UUID,                          -- source encounter (nullable to allow future manual invoices)
    status       TEXT NOT NULL,                 -- DRAFT, ISSUED, CANCELLED (paid-state derived)
    currency     TEXT NOT NULL DEFAULT 'INR',   -- no multi-currency
    version      BIGINT NOT NULL DEFAULT 0,     -- @Version: guards concurrent lifecycle transitions
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE invoice_line_item (
    id           UUID PRIMARY KEY,
    tenant_id    UUID NOT NULL,
    invoice_id   UUID NOT NULL,
    description  TEXT NOT NULL,
    amount_paise BIGINT NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Append-only record of payment already collected (no gateway integration).
CREATE TABLE payment (
    id           UUID PRIMARY KEY,
    tenant_id    UUID NOT NULL,
    invoice_id   UUID NOT NULL,
    amount_paise BIGINT NOT NULL,
    method       TEXT NOT NULL,                 -- CASH, CARD, UPI
    recorded_by  UUID,
    recorded_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_invoice_tenant ON invoice (tenant_id);
CREATE INDEX idx_invoice_encounter ON invoice (tenant_id, encounter_id);
CREATE INDEX idx_line_item_invoice ON invoice_line_item (tenant_id, invoice_id);
CREATE INDEX idx_payment_invoice ON payment (tenant_id, invoice_id);

ALTER TABLE invoice ENABLE ROW LEVEL SECURITY;
ALTER TABLE invoice FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON invoice
    USING      (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid);

ALTER TABLE invoice_line_item ENABLE ROW LEVEL SECURITY;
ALTER TABLE invoice_line_item FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON invoice_line_item
    USING      (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid);

ALTER TABLE payment ENABLE ROW LEVEL SECURITY;
ALTER TABLE payment FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON payment
    USING      (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.current_tenant', true), '')::uuid);

GRANT SELECT, INSERT, UPDATE, DELETE ON invoice, invoice_line_item, payment TO clinova_app;
