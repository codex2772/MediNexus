package com.clinova.billing;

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
 * Append-only record of payment already collected (ADR-0016). No update path — recording a payment is a
 * pure insert, so concurrent payment recording never conflicts. Tenant-scoped.
 */
@Entity
@Table(name = "payment")
@Filter(name = "tenantFilter", condition = "tenant_id = :tenantId")
public class Payment {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "invoice_id", nullable = false, updatable = false)
    private UUID invoiceId;

    @Column(name = "amount_paise", nullable = false, updatable = false)
    private long amountPaise;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private PaymentMethod method;

    @Column(name = "recorded_by", updatable = false)
    private UUID recordedBy;

    @Column(name = "recorded_at", nullable = false, updatable = false)
    private Instant recordedAt = Instant.now();

    protected Payment() {
    }

    public Payment(UUID id, UUID tenantId, UUID invoiceId, long amountPaise, PaymentMethod method, UUID recordedBy) {
        this.id = id;
        this.tenantId = tenantId;
        this.invoiceId = invoiceId;
        this.amountPaise = amountPaise;
        this.method = method;
        this.recordedBy = recordedBy;
    }

    public UUID getId() {
        return id;
    }

    public long getAmountPaise() {
        return amountPaise;
    }

    public PaymentMethod getMethod() {
        return method;
    }
}
