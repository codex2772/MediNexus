// Root build — see docs/architecture/adr/0011-backend-java-spring-boot.md
// Bounded contexts are Spring Modulith modules (packages) inside :app.
// Gradle subprojects are reserved for genuinely separable layers (shared-kernel, app).
plugins {
    java
}

allprojects {
    group = "com.clinova"
    version = "0.0.1-SNAPSHOT"

    repositories {
        mavenCentral()
    }
}
