package com.clinova.platform.security;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.core.env.Environment;

/**
 * Fail-fast guardrail (ADR-0013 Step 7): the {@code X-Clinova-Dev-Tenant-Slug} fallback must never be
 * active outside local/test. If {@code dev-header-fallback=true} while the active profiles are neither
 * {@code local} nor {@code test}, the application refuses to start — a dev shortcut cannot leak into a
 * real deployment.
 */
public class DevTenantFallbackGuard implements InitializingBean {

    private final boolean devHeaderFallbackEnabled;
    private final Environment environment;

    public DevTenantFallbackGuard(boolean devHeaderFallbackEnabled, Environment environment) {
        this.devHeaderFallbackEnabled = devHeaderFallbackEnabled;
        this.environment = environment;
    }

    @Override
    public void afterPropertiesSet() {
        if (devHeaderFallbackEnabled && !isLocalOrTest(environment)) {
            throw new IllegalStateException(
                    "clinova.security.tenant-resolution.dev-header-fallback=true is only permitted under "
                            + "the 'local' or 'test' Spring profile. Active profiles: "
                            + String.join(",", environment.getActiveProfiles())
                            + ". Refusing to start so the dev tenant-header shortcut cannot leak into a real deployment.");
        }
    }

    static boolean isLocalOrTest(Environment environment) {
        for (String profile : environment.getActiveProfiles()) {
            if ("local".equals(profile) || "test".equals(profile)) {
                return true;
            }
        }
        return false;
    }
}
