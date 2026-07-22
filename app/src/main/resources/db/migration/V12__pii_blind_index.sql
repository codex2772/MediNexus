-- PII/PHI field encryption (ADR-0020). The in-scope columns (patient.full_name/phone, lead.contact_*,
-- encounter.clinical_notes/diagnosis_code/prescription, invoice.recipient_name) are all TEXT already —
-- ciphertext (enc:<keyId>:<base64...>) fits without a type change. The only schema change is the blind
-- index that keeps exact-match phone dedupe working against non-deterministic ciphertext (ADR-0020 §4).
--
-- The actual encryption of existing rows happens in the paired Java migration V13 (it needs the key),
-- which runs immediately after this in the same Flyway pass.

ALTER TABLE patient ADD COLUMN phone_bidx TEXT;   -- HMAC-SHA256(blindKey, phone); deterministic, for WHERE phone_bidx = ?

CREATE INDEX idx_patient_phone_bidx ON patient (tenant_id, phone_bidx);
-- phone_bidx lives on the already-RLS-protected patient row; the new column inherits patient's grants.
