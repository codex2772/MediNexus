package com.clinova.scheduling;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Filter;

/**
 * Scheduling-specific attributes for a provider (Step 2). Provider identity lives in iam; this aggregate
 * references the iam user by id and holds only scheduling concerns (specialty, default slot duration),
 * respecting the module boundary. Tenant-scoped: RLS + defense-in-depth {@code tenantFilter}.
 */
@Entity
@Table(name = "schedule_provider")
@Filter(name = "tenantFilter", condition = "tenant_id = :tenantId")
public class ScheduleProvider {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "provider_user_id", nullable = false)
    private UUID providerUserId;

    @Column
    private String specialty;

    @Column(name = "default_slot_minutes", nullable = false)
    private int defaultSlotMinutes;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected ScheduleProvider() {
    }

    public ScheduleProvider(UUID id, UUID tenantId, UUID providerUserId, String specialty, int defaultSlotMinutes) {
        this.id = id;
        this.tenantId = tenantId;
        this.providerUserId = providerUserId;
        this.specialty = specialty;
        this.defaultSlotMinutes = defaultSlotMinutes;
    }

    public UUID getId() {
        return id;
    }

    public UUID getProviderUserId() {
        return providerUserId;
    }

    public String getSpecialty() {
        return specialty;
    }

    public int getDefaultSlotMinutes() {
        return defaultSlotMinutes;
    }
}
