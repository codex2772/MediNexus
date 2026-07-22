package com.clinova.audit;

import com.clinova.shared.AuditableEvent;
import com.clinova.shared.TenantContext;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.UUID;
import org.hibernate.Session;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * Turns every {@link AuditableEvent} into an audit record (Step 3) — the audit-on-write pattern
 * lives here, not scattered as inline logging in business code.
 *
 * <p>{@code @ApplicationModuleListener} = transactional + async + after-commit, backed by the
 * Spring Modulith event publication registry (ADR-0006): if this listener fails or the process
 * crashes, the publication stays incomplete and is retried on restart.
 *
 * <p>GOTCHA handled (Step 7): this runs on an async thread with no {@link TenantContext}. The
 * listener's transaction is opened by the proxy <em>before</em> this method body executes, and
 * opening a JDBC transaction acquires the connection — at which point the tenant resolver sees no
 * tenant and the connection's {@code app.current_tenant} is empty. So we cannot merely set
 * {@link TenantContext} here (too late for connection checkout). Instead we bind the tenant directly
 * onto the transaction's own connection via {@code doWork}, transaction-locally, before the insert.
 * This is exactly the "event listeners outside a web request must set app.current_tenant" note in
 * ADR-0005, made concrete.
 */
@Component
public class AuditEventListener {

    private final AuditLogRepository auditLog;
    private final PiiSnapshotRedactor redactor;

    @PersistenceContext
    private EntityManager entityManager;

    public AuditEventListener(AuditLogRepository auditLog, PiiSnapshotRedactor redactor) {
        this.auditLog = auditLog;
        this.redactor = redactor;
    }

    @ApplicationModuleListener
    public void on(AuditableEvent event) {
        bindTenantOnConnection(event.tenantId());
        TenantContext.set(event.tenantId(), event.actorId()); // keep the defense-in-depth @Filter aligned
        try {
            // Belt to ADR-0021's braces: strip any PII/PHI keys before the snapshot lands in audit_log.
            auditLog.save(new AuditLog(
                    UUID.randomUUID(),
                    event.tenantId(),
                    event.actorId(),
                    event.action(),
                    event.entityType(),
                    event.entityId(),
                    redactor.redact(event.newState()),
                    event.occurredAt()));
        } finally {
            TenantContext.clear();
        }
    }

    /** Sets app.current_tenant on the current transaction's connection (transaction-local). */
    private void bindTenantOnConnection(UUID tenantId) {
        entityManager.unwrap(Session.class).doWork(connection -> {
            try (var ps = connection.prepareStatement("SELECT set_config('app.current_tenant', ?, true)")) {
                ps.setString(1, tenantId.toString());
                ps.execute();
            }
        });
    }
}
