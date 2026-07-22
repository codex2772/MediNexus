package com.clinova.platform.security;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

/**
 * Proves the fail-fast guard (ADR-0013 Step 7) actually trips: the dev tenant-header fallback may not
 * be enabled outside the local/test profile. Plain unit test — no Spring context needed.
 */
class DevTenantFallbackGuardTest {

    @Test
    void refuses_to_start_when_fallback_enabled_outside_local_or_test() {
        MockEnvironment prod = new MockEnvironment();
        prod.setActiveProfiles("prod");

        assertThatThrownBy(() -> new DevTenantFallbackGuard(true, prod).afterPropertiesSet())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("dev-header-fallback")
                .hasMessageContaining("local")
                .hasMessageContaining("test");
    }

    @Test
    void allows_startup_when_fallback_enabled_under_local() {
        MockEnvironment local = new MockEnvironment();
        local.setActiveProfiles("local");
        assertThatCode(() -> new DevTenantFallbackGuard(true, local).afterPropertiesSet()).doesNotThrowAnyException();
    }

    @Test
    void allows_startup_when_fallback_enabled_under_test() {
        MockEnvironment test = new MockEnvironment();
        test.setActiveProfiles("test");
        assertThatCode(() -> new DevTenantFallbackGuard(true, test).afterPropertiesSet()).doesNotThrowAnyException();
    }

    @Test
    void allows_startup_when_fallback_disabled_in_prod() {
        MockEnvironment prod = new MockEnvironment();
        prod.setActiveProfiles("prod");
        assertThatCode(() -> new DevTenantFallbackGuard(false, prod).afterPropertiesSet()).doesNotThrowAnyException();
    }
}
