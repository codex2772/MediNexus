package com.clinova.patient;

import com.clinova.crypto.EncryptedStringConverter;
import com.clinova.crypto.FieldCipherHolder;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.FilterDef;
import org.hibernate.annotations.ParamDef;

/**
 * Patient aggregate (§9.1, trimmed to the spine: no ABHA/family/consent yet). Tenant-scoped.
 *
 * <p>Declares the shared {@code tenantFilter} definition once here (a single {@code @FilterDef} is
 * global); {@code AppUser} and {@code AuditLog} reference it via {@code @Filter}.
 */
@Entity
@Table(name = "patient")
@FilterDef(name = "tenantFilter", parameters = @ParamDef(name = "tenantId", type = UUID.class))
@Filter(name = "tenantFilter", condition = "tenant_id = :tenantId")
public class Patient {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(nullable = false, updatable = false)
    private String mrn;

    // PII/PHI encrypted at rest (ADR-0020 §3). Ciphertext in the DB, plaintext only in memory.
    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "full_name", nullable = false)
    private String fullName;

    @Convert(converter = EncryptedStringConverter.class)
    @Column
    private String phone;

    // Deterministic blind index of the phone, so exact-match dedupe still works (ADR-0020 §4). Not encrypted.
    @Column(name = "phone_bidx")
    private String phoneBidx;

    @Column
    private String gender;

    @Column(name = "date_of_birth")
    private LocalDate dateOfBirth;

    @Column(name = "facility_id")
    private UUID facilityId;

    @Column(name = "created_via", nullable = false)
    private String createdVia;

    @Column(nullable = false)
    private String status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected Patient() {
    }

    /** Keep the phone blind index in sync with the phone on every write (ADR-0020 §4). */
    @PrePersist
    @PreUpdate
    void syncPhoneBlindIndex() {
        this.phoneBidx = (phone == null || phone.isBlank()) ? null : FieldCipherHolder.blindIndex(phone);
    }

    public Patient(UUID id, UUID tenantId, String mrn, String fullName, String phone, String gender,
                   LocalDate dateOfBirth, UUID facilityId, String createdVia, String status) {
        this.id = id;
        this.tenantId = tenantId;
        this.mrn = mrn;
        this.fullName = fullName;
        this.phone = phone;
        this.gender = gender;
        this.dateOfBirth = dateOfBirth;
        this.facilityId = facilityId;
        this.createdVia = createdVia;
        this.status = status;
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public String getMrn() {
        return mrn;
    }

    public String getFullName() {
        return fullName;
    }

    public String getPhone() {
        return phone;
    }

    public String getGender() {
        return gender;
    }

    public LocalDate getDateOfBirth() {
        return dateOfBirth;
    }

    public String getStatus() {
        return status;
    }

    public UUID getFacilityId() {
        return facilityId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
