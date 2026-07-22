-- Wrapped key material for the KMS-backed field-encryption provider (ADR-0022). Holds ONLY the WRAPPED
-- form of each data key (DEK) and the blind-index key — opaque without the KEK, which lives in the KMS
-- and never enters the app. Deliberately NOT tenant-scoped: encryption keys are global to the deployment
-- (RLS handles tenant isolation of the data itself). Unused by the default LocalDevKeyProvider (dev/CI).

CREATE TABLE field_encryption_key (
    key_id       TEXT PRIMARY KEY,           -- DEK version (e.g. kms-1) or the blind-index key id
    purpose      TEXT NOT NULL,              -- DEK | BLIND_INDEX
    wrapped_key  TEXT NOT NULL,              -- KMS-wrapped key material (e.g. vault:v1:...) — safe to store
    is_current   BOOLEAN NOT NULL DEFAULT false,  -- the DEK new writes use (exactly one true among DEKs)
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Exactly one DEK is current at a time — enforced in the app (JdbcWrappedKeyStore.setCurrentDek does the
-- flip in one statement). A partial-unique DB index is deliberately NOT used: a single UPDATE that moves
-- the current flag would momentarily hold two true rows and trip such an index (Postgres per-row check).

GRANT SELECT, INSERT, UPDATE ON field_encryption_key TO clinova_app;
