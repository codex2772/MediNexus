package com.clinova.billing;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface InvoiceRepository extends JpaRepository<Invoice, UUID> {
    boolean existsByEncounterId(UUID encounterId);

    boolean existsByAdmissionId(UUID admissionId);

    boolean existsByDispenseId(UUID dispenseId);

    boolean existsByLabOrderId(UUID labOrderId);
}

interface BedDayTariffRepository extends JpaRepository<BedDayTariff, UUID> {
    java.util.Optional<BedDayTariff> findByFacilityIdAndWardType(UUID facilityId, com.clinova.ipd.WardType wardType);
}

interface InvoiceLineItemRepository extends JpaRepository<InvoiceLineItem, UUID> {
    List<InvoiceLineItem> findByInvoiceId(UUID invoiceId);
}

interface PaymentRepository extends JpaRepository<Payment, UUID> {
    List<Payment> findByInvoiceId(UUID invoiceId);
}
