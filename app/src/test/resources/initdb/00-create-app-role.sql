-- Runs once as the container superuser, BEFORE the app connects (Testcontainers withInitScript).
-- Creates the two least-privilege login roles. Table/view grants happen later in Flyway migrations.

-- Tenant-scoped app runtime role (subject to RLS).
CREATE ROLE clinova_app WITH LOGIN PASSWORD 'clinova_app';
GRANT CONNECT ON DATABASE clinova TO clinova_app;

-- Identity-resolution role (ADR-0013): reads ONLY the (slug -> tenant_id) directory. Granted in V3.
CREATE ROLE clinova_identity WITH LOGIN PASSWORD 'clinova_identity';
GRANT CONNECT ON DATABASE clinova TO clinova_identity;
