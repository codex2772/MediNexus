package com.clinova.platform.api;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * OpenAPI document for the Spring edge (ADR-0009 / ADR-0027). This spec — served at
 * {@code /v3/api-docs} — is the <b>contract the React client is generated from</b>: the frontend
 * regenerates its TypeScript types from this document rather than hand-writing DTOs, so client/server
 * drift is caught at build time.
 *
 * <p>Declares the {@code bearer-jwt} scheme (ADR-0012) as a global requirement so the generated client
 * and Swagger UI know every non-login endpoint expects an {@code Authorization: Bearer &lt;token&gt;}.
 * Tenant resolution (ADR-0013) is by host/subdomain and is therefore a transport concern, not a
 * documented body/header parameter.
 */
@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI clinovaOpenApi() {
        final String bearerScheme = "bearer-jwt";
        return new OpenAPI()
                .info(new Info()
                        .title("Clinova API")
                        .version("v0.1")
                        .description("""
                                Clinova platform edge API. Tenant is resolved from the request host/subdomain
                                (ADR-0013); authenticated endpoints require a Bearer JWT (ADR-0012). This document
                                is the source of truth for the generated React client (ADR-0027)."""))
                .components(new Components().addSecuritySchemes(bearerScheme, new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")
                        .description("Signed RS256 access token from POST /api/auth/login (ADR-0012).")))
                .addSecurityItem(new SecurityRequirement().addList(bearerScheme));
    }
}
