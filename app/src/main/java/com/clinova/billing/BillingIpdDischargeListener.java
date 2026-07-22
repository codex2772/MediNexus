package com.clinova.billing;

import com.clinova.ipd.PatientDischarged;
import com.clinova.shared.TenantContext;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.UUID;
import org.hibernate.Session;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * The Discharge → Billing trigger (ADR-0024): consumes {@link PatientDischarged} (billing depends on ipd,
 * one-way, exactly like {@code BillingEncounterListener} depends on encounter) and auto-drafts an inpatient
 * invoice with bed-day line items. Auto-draft, gate-issue (ADR-0016).
 *
 * <p>At-least-once safe: a redelivered/retried discharge that races another loses the {@code unique
 * (admission_id)} index; the {@code DataIntegrityViolationException} is swallowed here as "already
 * generated" — so exactly one inpatient invoice results.
 */
@Component
public class BillingIpdDischargeListener {

    private final InvoiceService invoices;

    @PersistenceContext
    private EntityManager entityManager;

    public BillingIpdDischargeListener(InvoiceService invoices) {
        this.invoices = invoices;
    }

    @ApplicationModuleListener
    public void on(PatientDischarged event) {
        bindTenantOnConnection(event.tenantId());
        TenantContext.set(event.tenantId(), event.actorId());
        try {
            invoices.createDraftFromAdmission(event.admissionId());
        } catch (DataIntegrityViolationException alreadyGenerated) {
            // A concurrent/redelivered discharge already created the invoice — idempotent, nothing to do.
        } finally {
            TenantContext.clear();
        }
    }

    private void bindTenantOnConnection(UUID tenantId) {
        entityManager.unwrap(Session.class).doWork(connection -> {
            try (var ps = connection.prepareStatement("SELECT set_config('app.current_tenant', ?, true)")) {
                ps.setString(1, tenantId.toString());
                ps.execute();
            }
        });
    }
}
