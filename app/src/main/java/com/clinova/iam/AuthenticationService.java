package com.clinova.iam;

import com.clinova.shared.AuthClaims;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Validates credentials and mints a signed JWT (ADR-0012). The tenant is resolved from the request
 * host (ADR-0013) and passed in — {@code null} means the host didn't resolve to a known tenant.
 *
 * <p><b>Enumeration-safe (Step 6):</b> unknown tenant, unknown user, and wrong password all return the
 * same {@code BadCredentialsException} → identical 401 body, and <b>exactly one bcrypt comparison runs
 * in every case</b> (against a dummy hash on the not-found paths) so timing doesn't distinguish them.
 */
@Service
public class AuthenticationService {

    public record IssuedToken(String token, String tokenType, long expiresInSeconds) {
    }

    private final AppUserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final JwtEncoder jwtEncoder;
    private final String issuer;
    private final long ttlSeconds;
    /** A real hash at the encoder's cost, compared on not-found paths to equalize timing. */
    private final String dummyHash;

    public AuthenticationService(AppUserRepository users, PasswordEncoder passwordEncoder, JwtEncoder jwtEncoder,
                                 @Value("${clinova.security.jwt.issuer}") String issuer,
                                 @Value("${clinova.security.jwt.ttl-seconds}") long ttlSeconds) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.jwtEncoder = jwtEncoder;
        this.issuer = issuer;
        this.ttlSeconds = ttlSeconds;
        this.dummyHash = passwordEncoder.encode("clinova-timing-equalizer");
    }

    @Transactional(readOnly = true)
    public IssuedToken authenticate(UUID tenantId, String email, String rawPassword) {
        // Caller has already bound TenantContext to tenantId (if non-null) so this lookup is RLS-scoped.
        AppUser user = (tenantId != null) ? users.findByEmail(email).orElse(null) : null;

        String hashToCheck = (user != null && user.getPasswordHash() != null) ? user.getPasswordHash() : dummyHash;
        boolean passwordMatches = passwordEncoder.matches(rawPassword, hashToCheck);

        if (user == null || !passwordMatches) {
            throw new BadCredentialsException("invalid_credentials");
        }

        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(issuer)
                .issuedAt(now)
                .expiresAt(now.plus(ttlSeconds, ChronoUnit.SECONDS))
                .subject(user.getId().toString())
                .claim(AuthClaims.TENANT_ID, tenantId.toString())
                .claim(AuthClaims.FACILITY_IDS, idList(user.getFacilityId()))
                .claim(AuthClaims.DEPARTMENT_IDS, idList(user.getDepartmentId()))
                .claim(AuthClaims.ROLES, List.of(user.getRole()))
                .build();

        String token = jwtEncoder.encode(JwtEncoderParameters.from(claims)).getTokenValue();
        return new IssuedToken(token, "Bearer", ttlSeconds);
    }

    private static List<String> idList(UUID id) {
        return id == null ? List.of() : List.of(id.toString());
    }
}
