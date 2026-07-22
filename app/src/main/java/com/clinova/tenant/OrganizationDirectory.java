package com.clinova.tenant;

import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Tenant enumeration for system-triggered jobs. The {@code organization} table is deliberately NOT
 * RLS-protected (it defines tenants; there is no tenant to scope it by), so {@code clinova_app} can
 * read every org with no tenant bound. The reminder poller (ADR-0018 §7) uses this to iterate tenants
 * and then set {@code TenantContext} per tenant before doing any RLS-scoped work.
 */
@Service
public class OrganizationDirectory {

    private final OrganizationRepository organizations;

    public OrganizationDirectory(OrganizationRepository organizations) {
        this.organizations = organizations;
    }

    @Transactional(readOnly = true)
    public List<UUID> allTenantIds() {
        return organizations.findAll().stream().map(Organization::getId).toList();
    }
}
