package com.clinova.platform.security;

import com.clinova.shared.HostTenantHolder;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.springframework.core.env.Environment;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Resolves the request's tenant from its host BEFORE authentication (ADR-0013). Extracts the leading
 * subdomain label as the tenant slug, resolves it to a {@code tenant_id} via {@link TenantDirectory},
 * and stashes it in {@link HostTenantHolder} for the rest of the request.
 *
 * <p>In production the host is trustworthy because the ingress only routes provisioned subdomains — the
 * app reading the header is not itself the guarantee; the routing layer is. For local/browser dev an
 * {@code X-Clinova-Dev-Tenant-Slug} header is honored ONLY under the local/test profile and an explicit
 * flag (guarded at startup by {@link DevTenantFallbackGuard}).
 */
public class TenantSlugResolutionFilter extends OncePerRequestFilter {

    private static final String DEV_SLUG_HEADER = "X-Clinova-Dev-Tenant-Slug";

    private final TenantDirectory directory;
    private final String baseDomainSuffix; // e.g. ".clinova.in"
    private final boolean devHeaderFallback;
    private final Environment environment;

    public TenantSlugResolutionFilter(TenantDirectory directory, String baseDomain,
                                      boolean devHeaderFallback, Environment environment) {
        this.directory = directory;
        this.baseDomainSuffix = "." + baseDomain.toLowerCase();
        this.devHeaderFallback = devHeaderFallback;
        this.environment = environment;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String slug = resolveSlug(request);
        UUID tenantId = (slug != null) ? directory.resolve(slug).orElse(null) : null;
        HostTenantHolder.set(slug, tenantId);
        try {
            chain.doFilter(request, response);
        } finally {
            HostTenantHolder.clear();
        }
    }

    private String resolveSlug(HttpServletRequest request) {
        String host = request.getHeader("Host");
        if (host != null) {
            int colon = host.indexOf(':');
            if (colon >= 0) {
                host = host.substring(0, colon);
            }
            host = host.toLowerCase();
            if (host.endsWith(baseDomainSuffix) && host.length() > baseDomainSuffix.length()) {
                String sub = host.substring(0, host.length() - baseDomainSuffix.length());
                int dot = sub.indexOf('.'); // leftmost label if multi-level
                String slug = (dot >= 0) ? sub.substring(0, dot) : sub;
                if (!slug.isBlank()) {
                    return slug;
                }
            }
        }
        if (devHeaderFallback && DevTenantFallbackGuard.isLocalOrTest(environment)) {
            String dev = request.getHeader(DEV_SLUG_HEADER);
            if (dev != null && !dev.isBlank()) {
                return dev.trim().toLowerCase();
            }
        }
        return null;
    }
}
