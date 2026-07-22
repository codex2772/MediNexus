package com.clinova.billing;

import com.clinova.pharmacy.MedicinesDispensed;
import com.clinova.shared.TenantContext;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.UUID;
import org.hibernate.Session;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * The Dispense → Billing trigger (ADR-0025 §4): consumes {@link MedicinesDispensed} (billing depends on
 * pharmacy, one-way — exactly like it depends on encounter/ipd) and auto-drafts a pharmacy invoice with one
 * TAXABLE line per dispensed medicine. Auto-draft, gate-issue (ADR-0016): the drug went out at dispense time;
 * the bill is a DRAFT the front desk reviews and issues.
 *
 * <p>At-least-once safe: a redelivered/retried dispense event that races another loses the {@code unique
 * (dispense_id)} index; the {@code DataIntegrityViolationException} is swallowed here as "already generated"
 * — so exactly one pharmacy invoice per dispense.
 */
@Component
public class BillingPharmacyDispenseListener {

    private final InvoiceService invoices;

    @PersistenceContext
    private EntityManager entityManager;

    public BillingPharmacyDispenseListener(InvoiceService invoices) {
        this.invoices = invoices;
    }

    @ApplicationModuleListener
    public void on(MedicinesDispensed event) {
        bindTenantOnConnection(event.tenantId());
        TenantContext.set(event.tenantId(), event.actorId());
        try {
            invoices.createDraftFromDispense(event.dispenseId());
        } catch (DataIntegrityViolationException alreadyGenerated) {
            // A concurrent/redelivered dispense already created the invoice — idempotent, nothing to do.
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
