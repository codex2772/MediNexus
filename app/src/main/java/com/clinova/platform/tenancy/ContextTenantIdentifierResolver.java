package com.clinova.platform.tenancy;

import com.clinova.shared.TenantContext;
import java.util.UUID;
import org.hibernate.context.spi.CurrentTenantIdentifierResolver;
import org.springframework.stereotype.Component;

/**
 * Tells Hibernate which tenant the current unit of work belongs to, read from {@link TenantContext}.
 * Returns {@link #SYSTEM} when no tenant is bound (e.g. creating an Organization, which is the
 * tenant root and not itself RLS-scoped).
 */
@Component
public class ContextTenantIdentifierResolver implements CurrentTenantIdentifierResolver<String> {

    public static final String SYSTEM = "system";

    @Override
    public String resolveCurrentTenantIdentifier() {
        UUID tenant = TenantContext.getTenant();
        return tenant != null ? tenant.toString() : SYSTEM;
    }

    @Override
    public boolean validateExistingCurrentSessions() {
        return false;
    }
}
