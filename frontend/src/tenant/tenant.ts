/*
 * Tenant resolution, client side (ADR-0013).
 *
 * In production the SPA is served from a per-tenant subdomain (sunrise.clinova.in) and the backend
 * resolves the tenant from the routed Host — the browser sends nothing extra. On localhost there are no
 * wildcard subdomains, so we fall back to the guarded X-Clinova-Dev-Tenant-Slug header (honored only
 * under the backend's local/test profile, refused to boot otherwise). Same slug either way; only the
 * transport differs.
 */
const DEV_SLUG = import.meta.env.VITE_DEV_TENANT_SLUG as string | undefined;

function isLocalHost(): boolean {
  const h = window.location.hostname;
  return h === 'localhost' || h === '127.0.0.1' || h === '[::1]' || h.endsWith('.local');
}

/** The tenant slug for the current context, or null if it can't be determined. */
export function currentTenantSlug(): string | null {
  if (isLocalHost()) return DEV_SLUG ?? null;
  const labels = window.location.hostname.split('.');
  return labels.length > 2 ? labels[0] : null; // <slug>.clinova.in
}

/** Whether the tenant must travel as the dev header (local) rather than via the routed Host (prod). */
export function usesDevTenantHeader(): boolean {
  return isLocalHost();
}
