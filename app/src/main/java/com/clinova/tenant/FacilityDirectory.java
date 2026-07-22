package com.clinova.tenant;

import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Tenant's public facility-supplier lookup (ADR-0017). Billing reads this at issue time to snapshot the
 * supplier's GST details onto the tax invoice. Returns empty unless the facility is GST-registered.
 */
@Service
public class FacilityDirectory {

    private final FacilityRepository facilities;

    public FacilityDirectory(FacilityRepository facilities) {
        this.facilities = facilities;
    }

    @Transactional(readOnly = true)
    public Optional<FacilitySupplier> findSupplier(UUID facilityId) {
        return facilities.findById(facilityId)
                .filter(f -> f.getGstin() != null && !f.getGstin().isBlank())
                .map(f -> new FacilitySupplier(f.getGstin(), f.getLegalName(), f.getAddressLine(), f.getStateCode()));
    }

    /** Does this facility exist in the current tenant? RLS-scoped. Used by IPD ward setup (ADR-0023). */
    @Transactional(readOnly = true)
    public boolean exists(UUID facilityId) {
        return facilities.findById(facilityId).isPresent();
    }
}
