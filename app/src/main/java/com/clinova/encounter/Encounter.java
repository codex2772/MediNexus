package com.clinova.encounter;

import com.clinova.crypto.EncryptedStringConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Filter;

/**
 * Minimal clinical Encounter (ADR-0001/0016). Simple vitals, free-text notes, a simple diagnosis code,
 * free-text prescription — no device/pharmacy/terminology integration. {@code appointmentId} is nullable
 * (booked visit or walk-in). Once COMPLETED it is immutable; completion emits the billing trigger.
 * Tenant-scoped: RLS + shared {@code tenantFilter}. Optimistic {@code @Version} guards concurrent completion.
 */
@Entity
@Table(name = "encounter")
@Filter(name = "tenantFilter", condition = "tenant_id = :tenantId")
public class Encounter {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "patient_id", nullable = false, updatable = false)
    private UUID patientId;

    @Column(name = "provider_user_id", nullable = false, updatable = false)
    private UUID providerUserId;

    @Column(name = "facility_id", nullable = false, updatable = false)
    private UUID facilityId;

    @Column(name = "department_id")
    private UUID departmentId;

    @Column(name = "appointment_id")
    private UUID appointmentId;

    @Column(name = "height_cm")
    private BigDecimal heightCm;

    @Column(name = "weight_kg")
    private BigDecimal weightKg;

    @Column(name = "bp_systolic")
    private Integer bpSystolic;

    @Column(name = "bp_diastolic")
    private Integer bpDiastolic;

    @Column(name = "temperature_c")
    private BigDecimal temperatureC;

    // Highest-sensitivity data on the platform — clinical free-text, encrypted at rest (ADR-0020 §3).
    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "clinical_notes")
    private String clinicalNotes;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "diagnosis_code")
    private String diagnosisCode;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "prescription")
    private String prescription;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private EncounterStatus status;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Version
    @Column(nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected Encounter() {
    }

    public static Encounter createDraft(UUID id, UUID tenantId, UUID patientId, UUID providerUserId,
                                        UUID facilityId, UUID departmentId, UUID appointmentId,
                                        BigDecimal heightCm, BigDecimal weightKg, Integer bpSystolic,
                                        Integer bpDiastolic, BigDecimal temperatureC, String clinicalNotes,
                                        String diagnosisCode, String prescription) {
        Encounter e = new Encounter();
        e.id = id;
        e.tenantId = tenantId;
        e.patientId = patientId;
        e.providerUserId = providerUserId;
        e.facilityId = facilityId;
        e.departmentId = departmentId;
        e.appointmentId = appointmentId;
        e.heightCm = heightCm;
        e.weightKg = weightKg;
        e.bpSystolic = bpSystolic;
        e.bpDiastolic = bpDiastolic;
        e.temperatureC = temperatureC;
        e.clinicalNotes = clinicalNotes;
        e.diagnosisCode = diagnosisCode;
        e.prescription = prescription;
        e.status = EncounterStatus.DRAFT;
        return e;
    }

    /** Sign-off. Only from DRAFT; immutable afterwards. Concurrent completes settled by @Version. */
    public void complete() {
        if (this.status != EncounterStatus.DRAFT) {
            throw new EncounterConflictException(this.id, "encounter is not DRAFT");
        }
        this.status = EncounterStatus.COMPLETED;
        this.completedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public UUID getPatientId() {
        return patientId;
    }

    public UUID getProviderUserId() {
        return providerUserId;
    }

    public UUID getFacilityId() {
        return facilityId;
    }

    public String getDiagnosisCode() {
        return diagnosisCode;
    }

    public String getClinicalNotes() {
        return clinicalNotes;
    }

    public String getPrescription() {
        return prescription;
    }

    public EncounterStatus getStatus() {
        return status;
    }
}
