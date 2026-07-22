-- Credential storage for real authentication (ADR-0012).
-- Algorithm-prefixed hash (e.g. {bcrypt}...); nullable so pre-existing users don't break, but every
-- user provisioned from now on gets one. Table-level grants already cover new columns.
ALTER TABLE app_user ADD COLUMN password_hash TEXT;
