package com.clinova.pharmacy;

import com.clinova.pharmacy.PharmacyExceptions.InvalidPharmacyRequestException;
import com.clinova.pharmacy.PharmacyExceptions.NotFoundException;
import com.clinova.shared.TenantContext;
import com.clinova.tenant.FacilityDirectory;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Pharmacy catalog + stock-in (ADR-0025). Medicines are tenant-level catalog data; stock-in is a simple
 * recorded event (append-only {@link StockReceipt}) that upserts on-hand {@link Stock} — NOT a supplier/PO
 * workflow (deferred). ORGADMIN/PHARMACIST via {@code canManagePharmacy} (RBAC at the controller).
 */
@Service
public class PharmacyService {

    public record AddMedicineCommand(String name, String form, String strength, String hsnSacCode,
                                     int gstRatePercent, boolean taxable, long unitPricePaise) {
    }

    public record ReceiveStockCommand(UUID medicineId, UUID facilityId, int quantity) {
    }

    private final MedicineRepository medicines;
    private final StockRepository stock;
    private final StockReceiptRepository receipts;
    private final FacilityDirectory facilities;
    private final ApplicationEventPublisher events;

    public PharmacyService(MedicineRepository medicines, StockRepository stock, StockReceiptRepository receipts,
                           FacilityDirectory facilities, ApplicationEventPublisher events) {
        this.medicines = medicines;
        this.stock = stock;
        this.receipts = receipts;
        this.facilities = facilities;
        this.events = events;
    }

    @Transactional
    public UUID addMedicine(AddMedicineCommand command) {
        UUID tenantId = requireTenant();
        UUID actor = TenantContext.getActor();
        if (command.name() == null || command.name().isBlank()) {
            throw new InvalidPharmacyRequestException("medicine name is required");
        }
        if (command.unitPricePaise() < 0) {
            throw new InvalidPharmacyRequestException("unit price must not be negative");
        }
        UUID id = UUID.randomUUID();
        medicines.save(new Medicine(id, tenantId, command.name(), command.form(), command.strength(),
                command.hsnSacCode(), command.gstRatePercent(), command.taxable(), command.unitPricePaise()));
        events.publishEvent(new MedicineAdded(tenantId, actor, id, command.name(), Instant.now(),
                Map.of("name", command.name(), "taxable", command.taxable(),
                        "gstRatePercent", command.gstRatePercent(), "unitPricePaise", command.unitPricePaise())));
        return id;
    }

    @Transactional
    public UUID receiveStock(ReceiveStockCommand command) {
        UUID tenantId = requireTenant();
        UUID actor = TenantContext.getActor();
        if (command.quantity() <= 0) {
            throw new InvalidPharmacyRequestException("received quantity must be positive");
        }
        if (medicines.findById(command.medicineId()).isEmpty()) {
            throw new NotFoundException("Medicine", command.medicineId());
        }
        if (!facilities.exists(command.facilityId())) {
            throw new NotFoundException("Facility", command.facilityId());
        }
        // Atomic upsert of on-hand stock (create-or-add), then record the stock-in append-only.
        stock.receive(UUID.randomUUID(), tenantId, command.facilityId(), command.medicineId(), command.quantity());
        UUID receiptId = UUID.randomUUID();
        receipts.save(new StockReceipt(receiptId, tenantId, command.facilityId(), command.medicineId(),
                command.quantity(), actor));
        events.publishEvent(new StockReceived(tenantId, actor, receiptId, command.medicineId(), command.facilityId(),
                command.quantity(), Instant.now(), Map.of("medicineId", command.medicineId().toString(),
                        "facilityId", command.facilityId().toString(), "quantity", command.quantity())));
        return receiptId;
    }

    private static UUID requireTenant() {
        UUID tenantId = TenantContext.getTenant();
        if (tenantId == null) {
            throw new IllegalStateException("No tenant bound to the current request");
        }
        return tenantId;
    }
}
