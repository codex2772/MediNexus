package com.clinova.shared;

import java.util.UUID;

/**
 * Request/transaction-scoped holder for the active tenant (organization) and actor (user).
 *
 * <p>This is the single source of truth the Hibernate {@code CurrentTenantIdentifierResolver}
 * reads to set {@code app.current_tenant} on the Postgres session (ADR-0005). It is a plain
 * {@link ThreadLocal}: web requests populate it in a servlet filter; async event listeners
 * (which run on a different thread) must re-establish it from the event envelope's tenant id
 * before doing any tenant-scoped write — see the audit listener.
 */
public final class TenantContext {

    public record Scope(UUID tenantId, UUID actorId) {}

    private static final ThreadLocal<Scope> HOLDER = new ThreadLocal<>();

    private TenantContext() {}

    public static void set(UUID tenantId, UUID actorId) {
        HOLDER.set(new Scope(tenantId, actorId));
    }

    public static UUID getTenant() {
        Scope s = HOLDER.get();
        return s == null ? null : s.tenantId();
    }

    public static UUID getActor() {
        Scope s = HOLDER.get();
        return s == null ? null : s.actorId();
    }

    public static boolean hasTenant() {
        return getTenant() != null;
    }

    public static void clear() {
        HOLDER.remove();
    }
}
