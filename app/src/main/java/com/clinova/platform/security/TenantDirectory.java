package com.clinova.platform.security;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The single context-free read path (ADR-0013): resolves a subdomain slug to a {@code tenant_id}.
 * Backed by a {@code JdbcTemplate} over the {@code clinova_identity} datasource, whose DB role can read
 * ONLY the {@code tenant_directory} view — no tenant data. This runs before any tenant context exists,
 * so it deliberately does not go through the RLS-scoped app role.
 */
public class TenantDirectory {

    private final JdbcTemplate jdbc;

    public TenantDirectory(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<UUID> resolve(String slug) {
        if (slug == null || slug.isBlank()) {
            return Optional.empty();
        }
        List<UUID> ids = jdbc.query(
                "SELECT tenant_id FROM tenant_directory WHERE slug = ?",
                (rs, rowNum) -> rs.getObject("tenant_id", UUID.class),
                slug);
        return ids.isEmpty() ? Optional.empty() : Optional.ofNullable(ids.get(0));
    }
}
