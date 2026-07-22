package com.clinova.lab;

import com.clinova.crypto.EncryptedStringConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Filter;

/**
 * An append-only lab result for one {@code (order, test)} (ADR-0026 §2) — the most sensitive clinical data in
 * the platform. {@code result_value} and {@code interpretation} are the patient's actual findings and are
 * <b>ENCRYPTED at rest</b> (ADR-0020). A correction is a NEW row with {@code is_amendment = true} — the
 * reported result is never edited in place (ADR-0026 §1). {@code unit}/{@code reference_range} are properties
 * of the test (plaintext); the coarse {@code abnormal_flag} is a deliberate low-granularity operational signal
 * (flagged residual, ADR-0026 §2). Tenant-scoped: RLS + tenantFilter.
 */
@Entity
@Table(name = "lab_result")
@Filter(name = "tenantFilter", condition = "tenant_id = :tenantId")
public class LabResult {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "order_id", nullable = false, updatable = false)
    private UUID orderId;

    @Column(name = "test_id", nullable = false, updatable = false)
    private UUID testId;

    // The actual finding — clinical, ENCRYPTED at rest (ADR-0020), never in events/audit (ADR-0021).
    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "result_value", nullable = false, updatable = false)
    private String resultValue;

    @Column(updatable = false)
    private String unit;

    @Column(name = "reference_range", updatable = false)
    private String referenceRange;

    @Enumerated(EnumType.STRING)
    @Column(name = "abnormal_flag", nullable = false, updatable = false)
    private LabAbnormalFlag abnormalFlag;

    // Free-text clinical interpretation — ENCRYPTED at rest.
    @Convert(converter = EncryptedStringConverter.class)
    @Column(updatable = false)
    private String interpretation;

    @Column(name = "is_amendment", nullable = false, updatable = false)
    private boolean amendment;

    @Column(name = "entered_by", updatable = false)
    private UUID enteredBy;

    @Column(name = "resulted_at", nullable = false, updatable = false)
    private Instant resultedAt = Instant.now();

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected LabResult() {
    }

    public LabResult(UUID id, UUID tenantId, UUID orderId, UUID testId, String resultValue, String unit,
                     String referenceRange, LabAbnormalFlag abnormalFlag, String interpretation,
                     boolean amendment, UUID enteredBy) {
        this.id = id;
        this.tenantId = tenantId;
        this.orderId = orderId;
        this.testId = testId;
        this.resultValue = resultValue;
        this.unit = unit;
        this.referenceRange = referenceRange;
        this.abnormalFlag = abnormalFlag;
        this.interpretation = interpretation;
        this.amendment = amendment;
        this.enteredBy = enteredBy;
    }

    public UUID getId() {
        return id;
    }

    public UUID getTestId() {
        return testId;
    }

    public String getResultValue() {
        return resultValue;
    }

    public String getUnit() {
        return unit;
    }

    public String getReferenceRange() {
        return referenceRange;
    }

    public LabAbnormalFlag getAbnormalFlag() {
        return abnormalFlag;
    }

    public String getInterpretation() {
        return interpretation;
    }

    public boolean isAmendment() {
        return amendment;
    }

    public Instant getResultedAt() {
        return resultedAt;
    }
}
