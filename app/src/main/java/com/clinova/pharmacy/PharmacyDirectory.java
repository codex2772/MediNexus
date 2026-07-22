package com.clinova.pharmacy;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Pharmacy's public read API (ADR-0025 §4). Lets billing read a dispense to build the inpatient... er,
 * pharmacy invoice — without reaching into pharmacy internals, exactly as billing reads
 * {@code EncounterDirectory}/{@code IpdDirectory} (one-way {@code billing → pharmacy}). The line DTO uses
 * dependency-neutral fields ({@code taxable} + rate + HSN) so pharmacy never imports billing's TaxCategory.
 */
@Service
public class PharmacyDirectory {

    /** A billable dispensed line — pricing/GST snapshotted at dispense time. */
    public record DispensedLine(String description, int quantity, long unitPricePaise, String hsnSacCode,
                                int gstRatePercent, boolean taxable) {
    }

    /** A dispense as billing sees it. */
    public record DispensedItems(UUID dispenseId, UUID patientId, UUID facilityId, List<DispensedLine> lines) {
    }

    private final DispenseRepository dispenses;
    private final DispenseRecordRepository dispenseRecords;

    public PharmacyDirectory(DispenseRepository dispenses, DispenseRecordRepository dispenseRecords) {
        this.dispenses = dispenses;
        this.dispenseRecords = dispenseRecords;
    }

    @Transactional(readOnly = true)
    public Optional<DispensedItems> findDispense(UUID dispenseId) {
        return dispenses.findById(dispenseId).map(dispense -> {
            List<DispensedLine> lines = dispenseRecords.findByDispenseId(dispenseId).stream()
                    .map(r -> new DispensedLine(r.getLineDescription(), r.getQuantity(), r.getUnitPricePaise(),
                            r.getHsnSacCode(), r.getGstRatePercent(), r.isTaxable()))
                    .toList();
            return new DispensedItems(dispenseId, dispense.getPatientId(), dispense.getFacilityId(), lines);
        });
    }
}
