package com.clinova.shared;

import java.util.UUID;

/**
 * Request-scoped holder for the tenant resolved from the request host (ADR-0013), populated before
 * authentication by the platform slug filter and read by the login controller and the JWT cross-check.
 * Shared (like {@link TenantContext}) so both the platform and iam modules use it without a
 * cross-module type dependency.
 *
 * <p>Distinct from {@link TenantContext} (the RLS-binding tenant): this is the tenant the request
 * <em>arrived on</em>, used to scope pre-auth login and to cross-check the JWT's tenant claim.
 */
public final class HostTenantHolder {

    public record ResolvedHost(String slug, UUID tenantId) {}

    private static final ThreadLocal<ResolvedHost> HOLDER = new ThreadLocal<>();

    private HostTenantHolder() {
    }

    public static void set(String slug, UUID tenantId) {
        HOLDER.set(new ResolvedHost(slug, tenantId));
    }

    public static UUID tenantId() {
        ResolvedHost r = HOLDER.get();
        return r == null ? null : r.tenantId();
    }

    public static String slug() {
        ResolvedHost r = HOLDER.get();
        return r == null ? null : r.slug();
    }

    public static void clear() {
        HOLDER.remove();
    }
}
