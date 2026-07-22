package com.clinova.lead;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Filter;

/** Append-only record of a manual contact attempt on a lead (Step 4). Tenant-scoped (RLS + filter). */
@Entity
@Table(name = "lead_contact_log")
@Filter(name = "tenantFilter", condition = "tenant_id = :tenantId")
public class LeadContactLog {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "lead_id", nullable = false, updatable = false)
    private UUID leadId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ContactChannel channel;

    @Column
    private String note;

    @Column(name = "staff_user_id")
    private UUID staffUserId;

    @Column(name = "contacted_at", nullable = false, updatable = false)
    private Instant contactedAt = Instant.now();

    protected LeadContactLog() {
    }

    public LeadContactLog(UUID id, UUID tenantId, UUID leadId, ContactChannel channel, String note, UUID staffUserId) {
        this.id = id;
        this.tenantId = tenantId;
        this.leadId = leadId;
        this.channel = channel;
        this.note = note;
        this.staffUserId = staffUserId;
    }

    public UUID getId() {
        return id;
    }
}
