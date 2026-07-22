package com.clinova.tenant;

/** Public supplier (facility) details a tax invoice needs. Exposed by {@link FacilityDirectory}. */
public record FacilitySupplier(String gstin, String legalName, String addressLine, String stateCode) {
}
