package com.clinova.pharmacy;

import com.clinova.encounter.EncounterDirectory;
import com.clinova.encounter.EncounterSummary;
import com.clinova.pharmacy.PharmacyExceptions.InsufficientStockException;
import com.clinova.pharmacy.PharmacyExceptions.InvalidPharmacyRequestException;
import com.clinova.pharmacy.PharmacyExceptions.NotFoundException;
import com.clinova.shared.TenantContext;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Dispensing (ADR-0025 §3): dispense one or more medicines against a completed Encounter's prescription.
 * The Rx is free-text (ADR-0016) — the system does NOT parse it; the pharmacist records what is dispensed
 * against the encounter <b>reference</b> (structured e-prescribing is deferred). Each line decrements stock
 * <b>atomically</b> (ADR-0025 §2); if any line lacks stock the whole dispense rolls back — a clean 409,
 * never negative stock, never a partial dispense. Emits {@link MedicinesDispensed} (billing consumes it).
 */
@Service
public class DispenseService {

    /** One medicine + quantity to dispense. */
    public record DispenseLine(UUID medicineId, int quantity) {
    }

    public record DispenseCommand(UUID encounterId, UUID facilityId, List<DispenseLine> lines) {
    }

    private final MedicineRepository medicines;
    private final StockRepository stock;
    private final DispenseRepository dispenses;
    private final DispenseRecordRepository dispenseRecords;
    private final EncounterDirectory encounters;
    private final ApplicationEventPublisher events;

    public DispenseService(MedicineRepository medicines, StockRepository stock, DispenseRepository dispenses,
                           DispenseRecordRepository dispenseRecords, EncounterDirectory encounters,
                           ApplicationEventPublisher events) {
        this.medicines = medicines;
        this.stock = stock;
        this.dispenses = dispenses;
        this.dispenseRecords = dispenseRecords;
        this.encounters = encounters;
        this.events = events;
    }

    @Transactional
    public UUID dispense(DispenseCommand command) {
        UUID tenantId = requireTenant();
        UUID actor = TenantContext.getActor();
        if (command.lines() == null || command.lines().isEmpty()) {
            throw new InvalidPharmacyRequestException("a dispense must have at least one line");
        }
        // Reference the prescription's Encounter (get the patient); the Rx free-text is NOT read/copied.
        EncounterSummary encounter = encounters.findSummary(command.encounterId())
                .orElseThrow(() -> new NotFoundException("Encounter (prescription)", command.encounterId()));

        UUID dispenseId = UUID.randomUUID();
        List<DispenseRecord> records = new ArrayList<>();
        for (DispenseLine line : command.lines()) {
            if (line.quantity() <= 0) {
                throw new InvalidPharmacyRequestException("dispensed quantity must be positive");
            }
            Medicine medicine = medicines.findById(line.medicineId())
                    .orElseThrow(() -> new NotFoundException("Medicine", line.medicineId()));
            // Atomic conditional decrement — the overselling guard (ADR-0025 §2). 0 rows => insufficient.
            if (stock.decrement(line.medicineId(), command.facilityId(), line.quantity()) == 0) {
                throw new InsufficientStockException(line.medicineId());
            }
            records.add(new DispenseRecord(UUID.randomUUID(), tenantId, dispenseId, line.medicineId(),
                    line.quantity(), medicine.getUnitPricePaise(), medicine.describe(), medicine.getHsnSacCode(),
                    medicine.getGstRatePercent(), medicine.isTaxable()));
        }

        dispenses.save(new Dispense(dispenseId, tenantId, command.facilityId(), command.encounterId(),
                encounter.patientId(), actor));
        dispenseRecords.saveAll(records);

        events.publishEvent(new MedicinesDispensed(tenantId, actor, dispenseId, encounter.patientId(),
                command.facilityId(), records.size(), Instant.now(),
                Map.of("patientId", encounter.patientId().toString(), "lineCount", records.size())));
        return dispenseId;
    }

    private static UUID requireTenant() {
        UUID tenantId = TenantContext.getTenant();
        if (tenantId == null) {
            throw new IllegalStateException("No tenant bound to the current request");
        }
        return tenantId;
    }
}
