package com.clinova;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Base for integration tests against a REAL Postgres (ADR-0011 §18 — no H2/mocks).
 *
 * <p>Two modes:
 * <ul>
 *   <li><b>Default (Testcontainers):</b> spins up {@code postgres:16}. The container superuser is
 *       {@code clinova_owner} (Flyway runs as it); an init script creates the least-privilege
 *       {@code clinova_app} role the app uses — so RLS is actually exercised (a superuser would
 *       bypass RLS and make the test lie).</li>
 *   <li><b>External DB:</b> set {@code -Dclinova.db.external=true} to skip Testcontainers and use the
 *       {@code application.yml} datasource/flyway coordinates (e.g. the docker-compose Postgres on
 *       localhost:5432). Useful where the JVM cannot reach the Docker socket directly.</li>
 * </ul>
 */
@SpringBootTest
public abstract class AbstractPostgresIT {

    private static final boolean EXTERNAL = Boolean.getBoolean("clinova.db.external");

    static final PostgreSQLContainer<?> POSTGRES = EXTERNAL ? null
            : new PostgreSQLContainer<>("postgres:16")
                    .withDatabaseName("clinova")
                    .withUsername("clinova_owner")
                    .withPassword("clinova_owner")
                    .withInitScript("initdb/00-create-app-role.sql");

    @BeforeAll
    static void startContainer() {
        if (POSTGRES != null) {
            POSTGRES.start();
        }
    }

    @AfterAll
    static void stopContainer() {
        if (POSTGRES != null) {
            POSTGRES.stop();
        }
    }

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        if (POSTGRES != null) {
            // App runtime -> least-privilege role (subject to RLS).
            registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
            registry.add("spring.datasource.username", () -> "clinova_app");
            registry.add("spring.datasource.password", () -> "clinova_app");
            // Flyway -> owner/superuser (DDL + role grants + RLS policies).
            registry.add("spring.flyway.url", POSTGRES::getJdbcUrl);
            registry.add("spring.flyway.user", POSTGRES::getUsername);
            registry.add("spring.flyway.password", POSTGRES::getPassword);
            // Identity resolution -> dedicated least-privilege role (ADR-0013).
            registry.add("clinova.security.tenant-resolution.datasource.url", POSTGRES::getJdbcUrl);
        }
        // External mode: application.yml defaults (localhost:5432, postgres owner, clinova_app app).
        registry.add("clinova.seed-demo-data", () -> "false");
    }
}
