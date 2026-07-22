package com.clinova.iam.web;

import com.clinova.iam.AuthenticationService;
import com.clinova.iam.AuthenticationService.IssuedToken;
import com.clinova.shared.HostTenantHolder;
import com.clinova.shared.TenantContext;
import jakarta.validation.constraints.NotBlank;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Minimal login (ADR-0012 + ADR-0013): validate credentials → issue JWT. The tenant is NO LONGER a
 * request field — it comes from the host-resolved tenant ({@link HostTenantHolder}), set before auth by
 * the slug filter. Only the source of tenant identity changed (from client JSON to routed host).
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    public record LoginRequest(@NotBlank String email, @NotBlank String password) {
    }

    public record TokenResponse(String accessToken, String tokenType, long expiresInSeconds) {
    }

    private final AuthenticationService authentication;

    public AuthController(AuthenticationService authentication) {
        this.authentication = authentication;
    }

    @PostMapping("/login")
    public TokenResponse login(@RequestBody LoginRequest request) {
        UUID hostTenant = HostTenantHolder.tenantId(); // may be null (unknown subdomain) -> treated as bad creds
        if (hostTenant != null) {
            TenantContext.set(hostTenant, null); // scope the RLS-protected user lookup to the resolved tenant
        }
        try {
            IssuedToken token = authentication.authenticate(hostTenant, request.email(), request.password());
            return new TokenResponse(token.token(), token.tokenType(), token.expiresInSeconds());
        } finally {
            TenantContext.clear();
        }
    }

    @ExceptionHandler(BadCredentialsException.class)
    @ResponseStatus(HttpStatus.UNAUTHORIZED)
    public Map<String, String> onBadCredentials(BadCredentialsException e) {
        return Map.of("error", "invalid_credentials");
    }
}
