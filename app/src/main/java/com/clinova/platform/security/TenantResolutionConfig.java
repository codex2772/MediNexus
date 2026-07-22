package com.clinova.platform.security;

import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Wiring for subdomain-based tenant resolution (ADR-0013): the directory lookup (over the dedicated
 * least-privilege {@code identityDataSource} declared in DataSourceConfig), the pre-auth filter, and
 * the fail-fast dev guard.
 */
@Configuration
public class TenantResolutionConfig {

    @Bean
    public TenantDirectory tenantDirectory(@Qualifier("identityDataSource") DataSource identityDataSource) {
        return new TenantDirectory(new JdbcTemplate(identityDataSource));
    }

    @Bean
    public TenantSlugResolutionFilter tenantSlugResolutionFilter(
            TenantDirectory tenantDirectory,
            @Value("${clinova.security.tenant-resolution.base-domain}") String baseDomain,
            @Value("${clinova.security.tenant-resolution.dev-header-fallback}") boolean devHeaderFallback,
            Environment environment) {
        return new TenantSlugResolutionFilter(tenantDirectory, baseDomain, devHeaderFallback, environment);
    }

    @Bean
    public DevTenantFallbackGuard devTenantFallbackGuard(
            @Value("${clinova.security.tenant-resolution.dev-header-fallback}") boolean devHeaderFallback,
            Environment environment) {
        return new DevTenantFallbackGuard(devHeaderFallback, environment);
    }
}
