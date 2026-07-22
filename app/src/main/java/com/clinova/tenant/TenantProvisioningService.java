package com.clinova.tenant;

import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Creates Organizations (the tenant root). Runs with no tenant bound — organization is not RLS-scoped. */
@Service
public class TenantProvisioningService {

    private final OrganizationRepository organizations;

    public TenantProvisioningService(OrganizationRepository organizations) {
        this.organizations = organizations;
    }

    @Transactional
    public UUID createOrganization(UUID id, String slug, String name) {
        organizations.save(new Organization(id, slug, name));
        return id;
    }

    @Transactional(readOnly = true)
    public boolean exists(UUID id) {
        return organizations.existsById(id);
    }
}
