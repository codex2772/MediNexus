plugins {
    java
    alias(libs.plugins.springBoot)
    alias(libs.plugins.springDepMgmt)
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

dependencyManagement {
    imports {
        mavenBom("org.springframework.modulith:spring-modulith-bom:${libs.versions.springModulith.get()}")
    }
}

dependencies {
    implementation(project(":shared-kernel"))

    // Web + persistence + AOP (for the tenant @Filter aspect, ADR-0005)
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-aop")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-validation")

    // Auth: resource server verifies JWTs; we self-issue via the Nimbus JwtEncoder (ADR-0012).
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-oauth2-resource-server")

    // OpenAPI spec at /v3/api-docs — the contract the React client is generated from (ADR-0009 / ADR-0027).
    implementation(libs.springdocOpenApi)

    // Spring Modulith: module model + native transactional outbox (event publication registry)
    implementation("org.springframework.modulith:spring-modulith-starter-core")
    implementation("org.springframework.modulith:spring-modulith-events-jdbc")
    implementation("org.springframework.modulith:spring-modulith-events-jackson")

    // Postgres + Flyway
    implementation("org.flywaydb:flyway-core")
    runtimeOnly("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")

    // Tests: real Postgres via Testcontainers (ADR-0011 §18 — no H2)
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.springframework.modulith:spring-modulith-starter-test")
    testImplementation("org.testcontainers:junit-jupiter")
    testImplementation("org.testcontainers:postgresql")
    testImplementation("org.awaitility:awaitility")
}

tasks.withType<Test> {
    useJUnitPlatform()
    // Forward Docker discovery to the forked test worker (Testcontainers). In CI/most machines this is
    // auto-detected; some local/sandboxed setups don't propagate env, so allow an explicit override via
    //   ./gradlew test -PdockerHost=unix:///path/to/docker.sock
    val dockerHost = (project.findProperty("dockerHost") as String?) ?: System.getenv("DOCKER_HOST")
    dockerHost?.let { environment("DOCKER_HOST", it) }
    (project.findProperty("dockerApiVersion") as String?)?.let { environment("DOCKER_API_VERSION", it) }
    environment("TESTCONTAINERS_RYUK_DISABLED",
        (project.findProperty("ryukDisabled") as String?) ?: System.getenv("TESTCONTAINERS_RYUK_DISABLED") ?: "false")
    // Run integration tests against an already-running Postgres (application.yml coords) instead of
    // Testcontainers:  ./gradlew test -PexternalDb=true   (needs `docker compose up -d postgres`)
    (project.findProperty("externalDb") as String?)?.let { systemProperty("clinova.db.external", it) }
    (project.findProperty("dbUrl") as String?)?.let {
        systemProperty("spring.datasource.url", it)
        systemProperty("spring.flyway.url", it)
        systemProperty("clinova.security.tenant-resolution.datasource.url", it) // identity datasource (ADR-0013)
    }
    // KMS integration test (ADR-0022) against a real local Vault:  ./gradlew test -PkmsTest=true
    //   -PvaultAddr=http://localhost:8200 -PvaultToken=root   (needs `docker compose up -d vault`).
    // Gated off by default so the suite never depends on an external key service.
    (project.findProperty("kmsTest") as String?)?.let { systemProperty("clinova.kms.test", it) }
    (project.findProperty("vaultAddr") as String?)?.let { systemProperty("clinova.vault.addr", it) }
    (project.findProperty("vaultToken") as String?)?.let { systemProperty("clinova.vault.token", it) }
}
