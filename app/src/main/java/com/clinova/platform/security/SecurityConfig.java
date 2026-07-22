package com.clinova.platform.security;

import com.clinova.shared.AuthClaims;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Auth wiring (ADR-0012). We are an OAuth2 <b>Resource Server</b> — every request's bearer JWT is
 * validated (signature + expiry + issuer) before it reaches a controller. We <b>self-issue</b> tokens
 * with a local RSA key via {@link JwtEncoder}, but verification is decoupled: point
 * {@code spring.security.oauth2.resourceserver.jwt.issuer-uri} at an external IdP and Boot's
 * auto-configured decoder supersedes ours ({@code @ConditionalOnMissingBean}) — a config change, not a
 * rearchitecture.
 *
 * <p>NOTE: the RSA keypair is generated at startup (ephemeral — tokens don't survive a restart). Fine
 * for the slice; production loads keys from a secret manager with rotation + a JWKS endpoint.
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    @Bean
    public RSAKey rsaJwk() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            KeyPair keyPair = generator.generateKeyPair();
            return new RSAKey.Builder((RSAPublicKey) keyPair.getPublic())
                    .privateKey(keyPair.getPrivate())
                    .keyID(UUID.randomUUID().toString())
                    .build();
        } catch (Exception e) {
            throw new IllegalStateException("Unable to generate RSA signing key", e);
        }
    }

    @Bean
    public JwtEncoder jwtEncoder(RSAKey rsaJwk) {
        JWKSource<SecurityContext> jwks = new ImmutableJWKSet<>(new JWKSet(rsaJwk));
        return new NimbusJwtEncoder(jwks);
    }

    /** Local-key decoder. Backs off automatically if an external issuer is configured (Boot builds one). */
    @Bean
    @ConditionalOnMissingBean(JwtDecoder.class)
    public JwtDecoder jwtDecoder(RSAKey rsaJwk, @Value("${clinova.security.jwt.issuer}") String issuer) {
        try {
            NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(rsaJwk.toRSAPublicKey())
                    .signatureAlgorithm(SignatureAlgorithm.RS256)
                    .build();
            decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(issuer)); // signature + exp + iss
            return decoder;
        } catch (Exception e) {
            throw new IllegalStateException("Unable to build JWT decoder", e);
        }
    }

    /** BCrypt via delegating encoder — hashes are algorithm-prefixed (`{bcrypt}`) so migrating to Argon2 later is per-login, no data migration. */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http, TenantSlugResolutionFilter slugFilter) throws Exception {
        JwtAuthenticationTenantFilter tenantFilter = new JwtAuthenticationTenantFilter();
        http
                .csrf(csrf -> csrf.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/auth/login", "/actuator/health").permitAll()
                        // OpenAPI spec + Swagger UI (ADR-0009 client-generation contract). Public in dev so the
                        // frontend build can pull the spec; PRODUCTION should disable/secure these (springdoc.*
                        // enabled=false or an authenticated matcher) — flagged in ADR-0027.
                        .requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(oauth -> oauth.jwt(jwt -> jwt.jwtAuthenticationConverter(rolesConverter())))
                // Resolve tenant from the host BEFORE auth (ADR-0013) — available to pre-auth login and
                // to the cross-check below.
                .addFilterBefore(slugFilter, BearerTokenAuthenticationFilter.class)
                // Bind TenantContext from verified claims + cross-check host vs claim AFTER validation;
                // unauthenticated requests are 401'd by the resource server before any binding happens.
                .addFilterAfter(tenantFilter, BearerTokenAuthenticationFilter.class);
        return http.build();
    }

    private JwtAuthenticationConverter rolesConverter() {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(jwt -> {
            Object claim = jwt.getClaim(AuthClaims.ROLES);
            if (!(claim instanceof Collection<?> roles)) {
                return List.of();
            }
            return roles.stream()
                    .map(Object::toString)
                    .map(role -> (GrantedAuthority) new SimpleGrantedAuthority("ROLE_" + role.toUpperCase()))
                    .toList();
        });
        return converter;
    }
}
