package com.clinova.tenant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * The tenant root (Organization → Facility → Department, §6.1). {@code id} IS the {@code tenant_id}
 * every other row carries. This table is deliberately NOT under RLS — it is the root above tenancy.
 * Facility/Department are modelled as scoping columns on downstream rows (§6.1), not built as
 * aggregates in the spine.
 */
@Entity
@Table(name = "organization")
public class Organization {

    @Id
    private UUID id;

    @Column(nullable = false)
    private String name;

    /** Subdomain label (ADR-0013), unique per deployment. Nullable for system/no-slug orgs. */
    @Column
    private String slug;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected Organization() {
    }

    public Organization(UUID id, String slug, String name) {
        this.id = id;
        this.slug = slug;
        this.name = name;
    }

    public UUID getId() {
        return id;
    }

    public String getSlug() {
        return slug;
    }

    public String getName() {
        return name;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
