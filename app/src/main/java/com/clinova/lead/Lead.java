package com.clinova.lead;

import com.clinova.crypto.EncryptedStringConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.UpdateTimestamp;

/**
 * Lead aggregate (ADR-0015) — the funnel entry point, separate from Patient. Tenant-scoped: RLS + the
 * shared {@code tenantFilter}. Conversion is guarded by an optimistic {@code @Version} so two concurrent
 * converts can't create two patients.
 */
@Entity
@Table(name = "lead")
@Filter(name = "tenantFilter", condition = "tenant_id = :tenantId")
public class Lead {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private LeadSource source;

    // PII encrypted at rest (ADR-0020 §3). No blind index: leads are never looked up by phone/email.
    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "contact_name", nullable = false)
    private String contactName;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "contact_phone")
    private String contactPhone;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "contact_email")
    private String contactEmail;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private LeadStatus status;

    @Column(name = "facility_id")
    private UUID facilityId;

    @Column(name = "department_id")
    private UUID departmentId;

    @Column(name = "assigned_staff_user_id")
    private UUID assignedStaffUserId;

    @Column(name = "converted_patient_id")
    private UUID convertedPatientId;

    @Column(name = "lost_reason")
    private String lostReason;

    @Version
    @Column(nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Lead() {
    }

    public static Lead capture(UUID id, UUID tenantId, LeadSource source, String contactName,
                               String contactPhone, String contactEmail, UUID facilityId,
                               UUID departmentId, UUID assignedStaffUserId) {
        Lead lead = new Lead();
        lead.id = id;
        lead.tenantId = tenantId;
        lead.source = source;
        lead.contactName = contactName;
        lead.contactPhone = contactPhone;
        lead.contactEmail = contactEmail;
        lead.facilityId = facilityId;
        lead.departmentId = departmentId;
        lead.assignedStaffUserId = assignedStaffUserId;
        lead.status = LeadStatus.NEW;
        return lead;
    }

    /** Move through the funnel. CONVERTED is not reachable here (use the conversion flow). */
    public void changeStatus(LeadStatus target, String reason) {
        if (this.status == LeadStatus.CONVERTED) {
            throw new LeadConflictException("Lead already converted; status is immutable");
        }
        if (target != LeadStatus.CONTACTED && target != LeadStatus.QUALIFIED && target != LeadStatus.LOST) {
            throw new IllegalArgumentException("Status change must be CONTACTED, QUALIFIED, or LOST");
        }
        this.status = target;
        this.lostReason = target == LeadStatus.LOST ? reason : null;
    }

    public void convert(UUID patientId) {
        if (this.status == LeadStatus.CONVERTED) {
            throw new LeadConflictException("Lead already converted");
        }
        this.status = LeadStatus.CONVERTED;
        this.convertedPatientId = patientId;
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public LeadStatus getStatus() {
        return status;
    }

    public String getContactName() {
        return contactName;
    }

    public String getContactPhone() {
        return contactPhone;
    }

    public UUID getFacilityId() {
        return facilityId;
    }

    public UUID getConvertedPatientId() {
        return convertedPatientId;
    }
}
