-- Subdomain-based tenant resolution (ADR-0013).
-- A slug per organization, and a minimal read-only directory that the dedicated identity role can
-- query — and NOTHING else.

ALTER TABLE organization ADD COLUMN slug TEXT;
CREATE UNIQUE INDEX uq_organization_slug ON organization (slug);

-- Exposes EXACTLY (slug, tenant_id) — no other organization columns, no other tables.
-- Runs with the (superuser) owner's rights, so the identity role needs SELECT on the view only.
CREATE VIEW tenant_directory AS
    SELECT slug, id AS tenant_id
    FROM organization
    WHERE slug IS NOT NULL;

-- clinova_identity: the ONE context-free read path (ADR-0013). It may read the (slug -> tenant_id)
-- mapping and absolutely nothing else. The role (LOGIN + CONNECT) is created by the DB init script;
-- its privileges are scoped here. Deliberately NO grants on organization/app_user/patient/audit_log.
GRANT USAGE ON SCHEMA public TO clinova_identity;
GRANT SELECT ON tenant_directory TO clinova_identity;
