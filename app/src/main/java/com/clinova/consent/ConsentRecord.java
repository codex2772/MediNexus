package com.clinova.consent;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Filter;

/**
 * One consent event for a {@code (subject, purpose)} (ADR-0019). <b>Append-only</b>: a grant or
 * withdrawal is a new row, never an update — effective status is derived from the latest record per
 * {@code (subjectType, subjectId, purpose)}. This preserves history, which for this module is close to
 * the actual compliance evidence DPDP requires (who consented/withdrew, when, and how). Tenant-scoped:
 * RLS + the shared {@code tenantFilter}. Consent is <b>tenant-level</b> (the org is the data fiduciary),
 * so there is deliberately no {@code facility_id} here.
 */
@Entity
@Table(name = "consent_record")
@Filter(name = "tenantFilter", condition = "tenant_id = :tenantId")
public class ConsentRecord {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Enumerated(EnumType.STRING)
    @Column(name = "subject_type", nullable = false, updatable = false)
    private ConsentSubjectType subjectType;

    @Column(name = "subject_id", nullable = false, updatable = false)
    private UUID subjectId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private ConsentPurpose purpose;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private ConsentStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "captured_via", nullable = false, updatable = false)
    private CapturedVia capturedVia;

    @Column(name = "captured_by_user_id", updatable = false)
    private UUID capturedByUserId;

    @Column(name = "notice_version", nullable = false, updatable = false)
    private String noticeVersion;

    @Column(name = "captured_at", nullable = false, updatable = false)
    private Instant capturedAt = Instant.now();

    protected ConsentRecord() {
    }

    public ConsentRecord(UUID id, UUID tenantId, ConsentSubjectType subjectType, UUID subjectId,
                         ConsentPurpose purpose, ConsentStatus status, CapturedVia capturedVia,
                         UUID capturedByUserId, String noticeVersion) {
        this.id = id;
        this.tenantId = tenantId;
        this.subjectType = subjectType;
        this.subjectId = subjectId;
        this.purpose = purpose;
        this.status = status;
        this.capturedVia = capturedVia;
        this.capturedByUserId = capturedByUserId;
        this.noticeVersion = noticeVersion;
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public ConsentSubjectType getSubjectType() {
        return subjectType;
    }

    public UUID getSubjectId() {
        return subjectId;
    }

    public ConsentPurpose getPurpose() {
        return purpose;
    }

    public ConsentStatus getStatus() {
        return status;
    }

    public CapturedVia getCapturedVia() {
        return capturedVia;
    }

    public String getNoticeVersion() {
        return noticeVersion;
    }

    public Instant getCapturedAt() {
        return capturedAt;
    }
}
