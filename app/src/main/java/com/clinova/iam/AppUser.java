package com.clinova.iam;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Filter;

/**
 * Minimal User aggregate (ADR-0005): belongs to one Organization ({@code tenant_id}), optionally
 * scoped to a facility/department, and holds a hashed credential (ADR-0012). Tenant-scoped: RLS +
 * defense-in-depth {@code tenantFilter}.
 */
@Entity
@Table(name = "app_user")
@Filter(name = "tenantFilter", condition = "tenant_id = :tenantId")
public class AppUser {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "facility_id")
    private UUID facilityId;

    @Column(name = "department_id")
    private UUID departmentId;

    @Column(nullable = false)
    private String email;

    @Column(name = "display_name", nullable = false)
    private String displayName;

    @Column(nullable = false)
    private String role;

    /** Algorithm-prefixed hash (e.g. {@code {bcrypt}...}), never the raw password. */
    @Column(name = "password_hash")
    private String passwordHash;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected AppUser() {
    }

    public AppUser(UUID id, UUID tenantId, UUID facilityId, UUID departmentId,
                   String email, String displayName, String role, String passwordHash) {
        this.id = id;
        this.tenantId = tenantId;
        this.facilityId = facilityId;
        this.departmentId = departmentId;
        this.email = email;
        this.displayName = displayName;
        this.role = role;
        this.passwordHash = passwordHash;
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public UUID getFacilityId() {
        return facilityId;
    }

    public UUID getDepartmentId() {
        return departmentId;
    }

    public String getEmail() {
        return email;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getRole() {
        return role;
    }

    public String getPasswordHash() {
        return passwordHash;
    }
}
