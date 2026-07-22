package com.clinova.ipd;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Filter;

/** A ward within a facility (ADR-0023) — physical infrastructure. Tenant-scoped: RLS + {@code tenantFilter}. */
@Entity
@Table(name = "ward")
@Filter(name = "tenantFilter", condition = "tenant_id = :tenantId")
public class Ward {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "facility_id", nullable = false, updatable = false)
    private UUID facilityId;

    @Column(name = "department_id")
    private UUID departmentId;

    @Column(nullable = false)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "ward_type", nullable = false)
    private WardType wardType;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected Ward() {
    }

    public Ward(UUID id, UUID tenantId, UUID facilityId, UUID departmentId, String name, WardType wardType) {
        this.id = id;
        this.tenantId = tenantId;
        this.facilityId = facilityId;
        this.departmentId = departmentId;
        this.name = name;
        this.wardType = wardType;
    }

    public UUID getId() {
        return id;
    }

    public UUID getFacilityId() {
        return facilityId;
    }

    public WardType getWardType() {
        return wardType;
    }
}
