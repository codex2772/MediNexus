package com.clinova.platform.security;

import com.clinova.shared.AuthClaims;
import com.clinova.shared.HostTenantHolder;
import com.clinova.shared.TenantContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * For an authenticated request: cross-checks the host-resolved tenant against the JWT's tenant claim
 * (ADR-0013 Step 5) and, on match, binds {@link TenantContext} from the verified claim (ADR-0012). The
 * header stand-in is gone; only the claim source changed — the ADR-0005 RLS mechanism is untouched.
 *
 * <p>Runs after the resource server's {@code BearerTokenAuthenticationFilter}. A mismatch — a token
 * from tenant A's subdomain replayed on tenant B's host, or an authenticated request with no resolved
 * host tenant — is rejected with <b>403</b> outright: RLS would still scope to A, but the token arrived
 * somewhere it shouldn't have.
 */
public class JwtAuthenticationTenantFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        boolean bound = false;
        try {
            Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
            if (authentication instanceof JwtAuthenticationToken jwtAuth) {
                Jwt jwt = jwtAuth.getToken();
                String tenant = jwt.getClaimAsString(AuthClaims.TENANT_ID);
                if (tenant != null && !tenant.isBlank()) {
                    UUID jwtTenant = UUID.fromString(tenant);
                    UUID hostTenant = HostTenantHolder.tenantId();
                    if (hostTenant == null || !hostTenant.equals(jwtTenant)) {
                        response.sendError(HttpServletResponse.SC_FORBIDDEN, "tenant host/token mismatch");
                        return; // do NOT continue the chain
                    }
                    String subject = jwt.getSubject();
                    UUID actor = (subject != null && !subject.isBlank()) ? UUID.fromString(subject) : null;
                    TenantContext.set(jwtTenant, actor);
                    bound = true;
                }
            }
            chain.doFilter(request, response);
        } finally {
            if (bound) {
                TenantContext.clear();
            }
        }
    }
}
