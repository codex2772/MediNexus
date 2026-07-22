package com.clinova.billing;

import com.clinova.encounter.EncounterCompleted;
import com.clinova.shared.TenantContext;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.UUID;
import org.hibernate.Session;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * The Encounter → Billing trigger (ADR-0016): consumes {@link EncounterCompleted} (billing depends on
 * encounter, one-way) and auto-creates a DRAFT invoice on the same Modulith event rail as every prior
 * cross-module flow. Runs async with no request context, so it re-binds the tenant onto its own
 * connection (ADR-0005 async pattern) before reading/writing under RLS.
 */
@Component
public class BillingEncounterListener {

    private final InvoiceService invoices;

    @PersistenceContext
    private EntityManager entityManager;

    public BillingEncounterListener(InvoiceService invoices) {
        this.invoices = invoices;
    }

    @ApplicationModuleListener
    public void on(EncounterCompleted event) {
        bindTenantOnConnection(event.tenantId());
        TenantContext.set(event.tenantId(), event.actorId());
        try {
            invoices.createDraftFromEncounter(event.encounterId());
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
