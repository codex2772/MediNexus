package com.clinova.pharmacy;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface MedicineRepository extends JpaRepository<Medicine, UUID> {
}

interface StockRepository extends JpaRepository<Stock, UUID> {

    Optional<Stock> findByMedicineIdAndFacilityId(UUID medicineId, UUID facilityId);

    /**
     * Atomic conditional decrement (ADR-0025 §2) — the overselling guard. Subtracts only if enough is on
     * hand; returns rows-affected (1 = decremented, 0 = insufficient/absent). No read-modify-write window,
     * so no version-retry thrash — the DB does the compare-and-subtract in one statement.
     */
    @Modifying
    @Query("UPDATE Stock s SET s.quantity = s.quantity - :qty "
            + "WHERE s.medicineId = :medicineId AND s.facilityId = :facilityId AND s.quantity >= :qty")
    int decrement(@Param("medicineId") UUID medicineId, @Param("facilityId") UUID facilityId, @Param("qty") int qty);

    /** Stock-in upsert (ADR-0025 §2): create the row or add to it, atomically. Mirrors the decrement. */
    @Modifying
    @Query(value = "INSERT INTO stock (id, tenant_id, facility_id, medicine_id, quantity) "
            + "VALUES (:id, :tenant, :facility, :medicine, :qty) "
            + "ON CONFLICT (tenant_id, facility_id, medicine_id) DO UPDATE SET quantity = stock.quantity + EXCLUDED.quantity",
            nativeQuery = true)
    int receive(@Param("id") UUID id, @Param("tenant") UUID tenant, @Param("facility") UUID facility,
                @Param("medicine") UUID medicine, @Param("qty") int qty);
}

interface DispenseRepository extends JpaRepository<Dispense, UUID> {
}

interface DispenseRecordRepository extends JpaRepository<DispenseRecord, UUID> {
    List<DispenseRecord> findByDispenseId(UUID dispenseId);
}

interface StockReceiptRepository extends JpaRepository<StockReceipt, UUID> {
}
