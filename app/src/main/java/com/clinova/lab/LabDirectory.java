package com.clinova.lab;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Lab's public read API (ADR-0026 §4). Lets billing read an order's billable tests to build the invoice —
 * without reaching into lab internals, exactly as billing reads {@code EncounterDirectory}/{@code
 * PharmacyDirectory} (one-way {@code billing → lab}). The line DTO is dependency-neutral ({@code taxable}
 * boolean + rate + HSN) so lab never imports billing's TaxCategory. Exposes NO result values — billing bills
 * the ordered tests, it never sees the clinical findings.
 */
@Service
public class LabDirectory {

    /** A billable ordered test — pricing/GST snapshotted at order time. */
    public record OrderedTestLine(String description, long unitPricePaise, String hsnSacCode,
                                  int gstRatePercent, boolean taxable) {
    }

    /** A lab order as billing sees it (tests only, no results). */
    public record OrderedTests(UUID orderId, UUID patientId, UUID facilityId, List<OrderedTestLine> lines) {
    }

    private final LabOrderRepository orders;
    private final LabOrderItemRepository orderItems;

    public LabDirectory(LabOrderRepository orders, LabOrderItemRepository orderItems) {
        this.orders = orders;
        this.orderItems = orderItems;
    }

    @Transactional(readOnly = true)
    public Optional<OrderedTests> findOrder(UUID orderId) {
        return orders.findById(orderId).map(order -> {
            List<OrderedTestLine> lines = orderItems.findByOrderId(orderId).stream()
                    .map(i -> new OrderedTestLine(i.getLineDescription(), i.getUnitPricePaise(), i.getHsnSacCode(),
                            i.getGstRatePercent(), i.isTaxable()))
                    .toList();
            return new OrderedTests(orderId, order.getPatientId(), order.getFacilityId(), lines);
        });
    }
}
