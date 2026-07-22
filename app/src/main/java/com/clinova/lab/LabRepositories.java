package com.clinova.lab;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Package-private Spring Data repositories for the lab module (ADR-0026). */
interface LabTestRepository extends JpaRepository<LabTest, UUID> {
}

interface LabOrderRepository extends JpaRepository<LabOrder, UUID> {
}

interface LabOrderItemRepository extends JpaRepository<LabOrderItem, UUID> {
    List<LabOrderItem> findByOrderId(UUID orderId);
}

interface LabResultRepository extends JpaRepository<LabResult, UUID> {
    List<LabResult> findByOrderIdOrderByResultedAtAsc(UUID orderId);
}
