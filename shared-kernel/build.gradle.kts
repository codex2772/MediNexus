// Shared kernel: pure-Java types used across bounded contexts (TenantContext, AuditableEvent).
// No framework dependencies on purpose — every module may depend on this; it depends on nothing.
plugins {
    `java-library`
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

tasks.withType<Test> { useJUnitPlatform() }
