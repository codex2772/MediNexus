package com.clinova;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

/**
 * Step 1 guardrail: fails the build if any bounded-context boundary is violated (a module reaching
 * into another module's internals, or a dependency cycle). Real from commit one — not bolted on later.
 */
class ModularityTests {

    private static final ApplicationModules MODULES = ApplicationModules.of(ClinovaApplication.class);

    @Test
    void bounded_context_boundaries_are_respected() {
        MODULES.verify();
    }

    @Test
    void print_module_structure() {
        MODULES.forEach(System.out::println);
    }
}
