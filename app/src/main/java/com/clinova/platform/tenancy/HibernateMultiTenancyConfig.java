package com.clinova.platform.tenancy;

import org.hibernate.cfg.AvailableSettings;
import org.springframework.boot.autoconfigure.orm.jpa.HibernatePropertiesCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Activates Hibernate multi-tenancy (ADR-0005) by wiring our RLS connection provider and the
 * context-based tenant resolver into the Hibernate {@code SessionFactory}. Presence of a
 * connection provider is what puts Hibernate 6 into multi-tenant mode.
 */
@Configuration
public class HibernateMultiTenancyConfig {

    @Bean
    public HibernatePropertiesCustomizer multiTenancyCustomizer(
            RlsMultiTenantConnectionProvider connectionProvider,
            ContextTenantIdentifierResolver tenantResolver) {
        return properties -> {
            properties.put(AvailableSettings.MULTI_TENANT_CONNECTION_PROVIDER, connectionProvider);
            properties.put(AvailableSettings.MULTI_TENANT_IDENTIFIER_RESOLVER, tenantResolver);
        };
    }
}
