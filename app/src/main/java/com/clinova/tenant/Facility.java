package com.clinova.tenant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Filter;

/**
 * Facility registry (ADR-0017). GST registration is state-wise, so GSTIN + legal entity name/address +
 * state code live at the facility level (one GSTIN per facility, v1). Tenant-scoped: RLS + shared filter.
 * Facility ids are the same UUIDs already used as scoping columns elsewhere (§6.1).
 */
@Entity
@Table(name = "facility")
@Filter(name = "tenantFilter", condition = "tenant_id = :tenantId")
public class Facility {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(nullable = false)
    private String name;

    /** 15-char GST registration number; null until the facility is GST-registered. */
    @Column
    private String gstin;

    @Column(name = "legal_name")
    private String legalName;

    @Column(name = "address_line")
    private String addressLine;

    /** GST state code / place of supply for intra-state supply (ADR-0017). */
    @Column(name = "state_code")
    private String stateCode;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected Facility() {
    }

    public Facility(UUID id, UUID tenantId, String name, String gstin, String legalName,
                    String addressLine, String stateCode) {
        this.id = id;
        this.tenantId = tenantId;
        this.name = name;
        this.gstin = gstin;
        this.legalName = legalName;
        this.addressLine = addressLine;
        this.stateCode = stateCode;
    }

    public UUID getId() {
        return id;
    }

    public String getGstin() {
        return gstin;
    }

    public String getLegalName() {
        return legalName;
    }

    public String getAddressLine() {
        return addressLine;
    }

    public String getStateCode() {
        return stateCode;
    }
}
