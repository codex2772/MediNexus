package com.clinova.platform.persistence;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/**
 * Two datasources (ADR-0013): the {@code @Primary} app datasource ({@code clinova_app}, subject to RLS)
 * used by JPA, and a dedicated {@code identityDataSource} ({@code clinova_identity}) used only for
 * slug -> tenant_id resolution. Declared explicitly because a second DataSource bean makes Spring Boot
 * back off its single-datasource auto-config. Flyway keeps its own datasource via {@code spring.flyway.*}.
 */
@Configuration
public class DataSourceConfig {

    @Bean
    @Primary
    @ConfigurationProperties("spring.datasource")
    public DataSourceProperties appDataSourceProperties() {
        return new DataSourceProperties();
    }

    @Bean
    @Primary
    @ConfigurationProperties("spring.datasource.hikari")
    public HikariDataSource dataSource(@Qualifier("appDataSourceProperties") DataSourceProperties properties) {
        return properties.initializeDataSourceBuilder().type(HikariDataSource.class).build();
    }

    @Bean
    @ConfigurationProperties("clinova.security.tenant-resolution.datasource")
    public DataSourceProperties identityDataSourceProperties() {
        return new DataSourceProperties();
    }

    /** Least-privilege pool (ADR-0013): its role can read ONLY the (slug -> tenant_id) directory. */
    @Bean
    public HikariDataSource identityDataSource(
            @Qualifier("identityDataSourceProperties") DataSourceProperties properties) {
        HikariDataSource ds = properties.initializeDataSourceBuilder().type(HikariDataSource.class).build();
        ds.setPoolName("clinova-identity-pool");
        ds.setMaximumPoolSize(4);
        return ds;
    }
}
