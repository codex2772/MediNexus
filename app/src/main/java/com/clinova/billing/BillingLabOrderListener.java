package com.clinova.billing;

import com.clinova.lab.LabOrdered;
import com.clinova.shared.TenantContext;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.UUID;
import org.hibernate.Session;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * The LabOrder → Billing trigger (ADR-0026 §4): consumes {@link LabOrdered} (billing depends on lab, one-way —
 * like encounter/ipd/pharmacy) and auto-drafts a lab invoice with one line per ordered test. Billing happens
 * at <b>order time</b> (ADR-0026 §4): the commitment is placing the order, not reporting the result. Auto-draft,
 * gate-issue (ADR-0016).
 *
 * <p>At-least-once safe: a redelivered/retried order event that races another loses the {@code unique
 * (lab_order_id)} index; the {@code DataIntegrityViolationException} is swallowed here as "already generated" —
 * so exactly one invoice per lab order.
 */
@Component
public class BillingLabOrderListener {

    private final InvoiceService invoices;

    @PersistenceContext
    private EntityManager entityManager;

    public BillingLabOrderListener(InvoiceService invoices) {
        this.invoices = invoices;
    }

    @ApplicationModuleListener
    public void on(LabOrdered event) {
        bindTenantOnConnection(event.tenantId());
        TenantContext.set(event.tenantId(), event.actorId());
        try {
            invoices.createDraftFromLabOrder(event.orderId());
        } catch (DataIntegrityViolationException alreadyGenerated) {
            // A concurrent/redelivered order already created the invoice — idempotent, nothing to do.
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
