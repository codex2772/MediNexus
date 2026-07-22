package com.clinova.lab;

import com.clinova.encounter.EncounterDirectory;
import com.clinova.encounter.EncounterSummary;
import com.clinova.lab.LabExceptions.FacilityMismatchException;
import com.clinova.lab.LabExceptions.InvalidLabRequestException;
import com.clinova.lab.LabExceptions.LabConflictException;
import com.clinova.lab.LabExceptions.NotFoundException;
import com.clinova.shared.TenantContext;
import com.clinova.tenant.FacilityDirectory;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The lab workflow (ADR-0026 §1/§3): a DOCTOR raises an order against an encounter; a LAB_TECHNICIAN collects
 * the sample, enters results (the versioned {@code COLLECTED → RESULTED} transition), and reports it (the
 * immutable {@code RESULTED → REPORTED} sign-off). Corrections are appended, never edited. Result reads are
 * audited (ADR-0020 audit-on-read). Every write rides the audit rail (ADR-0021 — ids only, never the value).
 */
@Service
public class LabOrderService {

    public record OrderCommand(UUID encounterId, UUID facilityId, List<UUID> testIds) {
    }

    public record ResultEntry(UUID testId, String resultValue, String unit, String referenceRange,
                              LabAbnormalFlag abnormalFlag, String interpretation) {
    }

    public record ResultCommand(UUID orderId, UUID facilityId, List<ResultEntry> entries) {
    }

    public record AmendCommand(UUID orderId, UUID facilityId, ResultEntry entry) {
    }

    /** A decrypted result line, returned only by the audited {@link #viewResults} read. */
    public record LabResultView(UUID testId, String resultValue, String unit, String referenceRange,
                                LabAbnormalFlag abnormalFlag, String interpretation, boolean amendment,
                                Instant resultedAt) {
    }

    public record LabResultsView(UUID orderId, UUID patientId, String status, List<LabResultView> results) {
    }

    private final LabTestRepository tests;
    private final LabOrderRepository orders;
    private final LabOrderItemRepository orderItems;
    private final LabResultRepository results;
    private final EncounterDirectory encounters;
    private final FacilityDirectory facilities;
    private final ApplicationEventPublisher events;

    public LabOrderService(LabTestRepository tests, LabOrderRepository orders, LabOrderItemRepository orderItems,
                           LabResultRepository results, EncounterDirectory encounters, FacilityDirectory facilities,
                           ApplicationEventPublisher events) {
        this.tests = tests;
        this.orders = orders;
        this.orderItems = orderItems;
        this.results = results;
        this.encounters = encounters;
        this.facilities = facilities;
        this.events = events;
    }

    /** Raise an order (DOCTOR). Snapshots the ordered tests as billable lines and emits {@link LabOrdered}. */
    @Transactional
    public UUID order(OrderCommand command) {
        UUID tenantId = requireTenant();
        UUID actor = TenantContext.getActor();
        if (command.testIds() == null || command.testIds().isEmpty()) {
            throw new InvalidLabRequestException("an order must include at least one test");
        }
        if (!facilities.exists(command.facilityId())) {
            throw new NotFoundException("Facility", command.facilityId());
        }
        EncounterSummary encounter = encounters.findSummary(command.encounterId())
                .orElseThrow(() -> new NotFoundException("Encounter", command.encounterId()));

        UUID orderId = UUID.randomUUID();
        List<LabOrderItem> items = new ArrayList<>();
        for (UUID testId : command.testIds()) {
            LabTest test = tests.findById(testId)
                    .orElseThrow(() -> new NotFoundException("LabTest", testId));
            items.add(new LabOrderItem(UUID.randomUUID(), tenantId, orderId, test.getId(), test.describe(),
                    test.getUnitPricePaise(), test.getHsnSacCode(), test.getGstRatePercent(), test.isTaxable()));
        }

        orders.save(new LabOrder(orderId, tenantId, command.facilityId(), command.encounterId(),
                encounter.patientId(), actor));
        orderItems.saveAll(items);

        events.publishEvent(new LabOrdered(tenantId, actor, orderId, encounter.patientId(), command.facilityId(),
                command.encounterId(), items.size(), Instant.now(),
                Map.of("patientId", encounter.patientId().toString(), "testCount", items.size())));
        return orderId;
    }

    /** ORDERED → COLLECTED (LAB_TECHNICIAN). */
    @Transactional
    public void collectSample(UUID orderId, UUID facilityId) {
        LabOrder order = loadInFacility(orderId, facilityId);
        order.collectSample();
        saveGuarded(order);
        publishStatus(order, "LAB_SAMPLE_COLLECTED", Map.of("status", order.getStatus().name()));
    }

    /**
     * Enter results (LAB_TECHNICIAN) — the versioned {@code COLLECTED → RESULTED} transition. Two technicians
     * resulting the same order race on {@code @Version}: one wins, the other gets a clean 409 (and its appended
     * results roll back with the tx). The result values are ENCRYPTED (ADR-0020); the event carries only ids.
     */
    @Transactional
    public void resultOrder(ResultCommand command) {
        UUID tenantId = requireTenant();
        UUID actor = TenantContext.getActor();
        LabOrder order = loadInFacility(command.orderId(), command.facilityId());
        if (command.entries() == null || command.entries().isEmpty()) {
            throw new InvalidLabRequestException("at least one result is required");
        }
        Set<UUID> orderedTestIds = orderItems.findByOrderId(order.getId()).stream()
                .map(LabOrderItem::getTestId).collect(Collectors.toSet());

        order.markResulted();
        List<LabResult> rows = new ArrayList<>();
        for (ResultEntry entry : command.entries()) {
            rows.add(buildResult(tenantId, order.getId(), orderedTestIds, entry, false, actor));
        }
        saveGuarded(order);
        results.saveAll(rows);
        publishStatus(order, "LAB_RESULTS_ENTERED",
                Map.of("status", order.getStatus().name(), "resultCount", rows.size()));
    }

    /** RESULTED → REPORTED (LAB_TECHNICIAN) — the immutable sign-off. Single-winner under contention. */
    @Transactional
    public void report(UUID orderId, UUID facilityId) {
        LabOrder order = loadInFacility(orderId, facilityId);
        order.report();
        saveGuarded(order);
        publishStatus(order, "LAB_ORDER_REPORTED", Map.of("status", order.getStatus().name()));
    }

    /** ORDERED/COLLECTED → CANCELLED (LAB_TECHNICIAN) — only before results exist. */
    @Transactional
    public void cancel(UUID orderId, UUID facilityId) {
        LabOrder order = loadInFacility(orderId, facilityId);
        order.cancel();
        saveGuarded(order);
        publishStatus(order, "LAB_ORDER_CANCELLED", Map.of("status", order.getStatus().name()));
    }

    /**
     * Append a correction to a REPORTED order (ADR-0026 §1) — a NEW {@link LabResult} with
     * {@code is_amendment = true}; the reported result is never edited in place. Status stays REPORTED.
     */
    @Transactional
    public void amendResult(AmendCommand command) {
        UUID tenantId = requireTenant();
        UUID actor = TenantContext.getActor();
        LabOrder order = loadInFacility(command.orderId(), command.facilityId());
        order.assertAmendable();
        Set<UUID> orderedTestIds = orderItems.findByOrderId(order.getId()).stream()
                .map(LabOrderItem::getTestId).collect(Collectors.toSet());
        results.save(buildResult(tenantId, order.getId(), orderedTestIds, command.entry(), true, actor));
        publishStatus(order, "LAB_RESULT_AMENDED",
                Map.of("status", order.getStatus().name(), "testId", command.entry().testId().toString()));
    }

    /**
     * View the decrypted results, auditing the access (ADR-0026 §2 / ADR-0020 §5). Runs read-write because the
     * {@link LabResultViewed} audit event must be persisted — a read that records who looked. The result value
     * is decrypted in-flight and returned; it is NEVER put into the audit event.
     */
    @Transactional
    public LabResultsView viewResults(UUID orderId, UUID facilityId) {
        UUID tenantId = requireTenant();
        UUID actor = TenantContext.getActor();
        LabOrder order = loadInFacility(orderId, facilityId);
        List<LabResultView> views = results.findByOrderIdOrderByResultedAtAsc(orderId).stream()
                .map(r -> new LabResultView(r.getTestId(), r.getResultValue(), r.getUnit(), r.getReferenceRange(),
                        r.getAbnormalFlag(), r.getInterpretation(), r.isAmendment(), r.getResultedAt()))
                .toList();

        events.publishEvent(new LabResultViewed(tenantId, actor, orderId, order.getPatientId(), Instant.now(),
                Map.of("orderId", orderId.toString(), "patientId", order.getPatientId().toString(),
                        "resultCount", views.size())));
        return new LabResultsView(orderId, order.getPatientId(), order.getStatus().name(), views);
    }

    private LabResult buildResult(UUID tenantId, UUID orderId, Set<UUID> orderedTestIds, ResultEntry entry,
                                  boolean amendment, UUID actor) {
        if (entry.resultValue() == null || entry.resultValue().isBlank()) {
            throw new InvalidLabRequestException("result value is required");
        }
        if (!orderedTestIds.contains(entry.testId())) {
            throw new InvalidLabRequestException("test " + entry.testId() + " is not part of this order");
        }
        LabAbnormalFlag flag = entry.abnormalFlag() != null ? entry.abnormalFlag() : LabAbnormalFlag.NORMAL;
        return new LabResult(UUID.randomUUID(), tenantId, orderId, entry.testId(), entry.resultValue(),
                entry.unit(), entry.referenceRange(), flag, entry.interpretation(), amendment, actor);
    }

    private LabOrder loadInFacility(UUID orderId, UUID facilityId) {
        LabOrder order = orders.findById(orderId)
                .orElseThrow(() -> new NotFoundException("LabOrder", orderId));
        if (!order.getFacilityId().equals(facilityId)) {
            throw new FacilityMismatchException(orderId);
        }
        return order;
    }

    private void saveGuarded(LabOrder order) {
        try {
            orders.saveAndFlush(order);
        } catch (OptimisticLockingFailureException e) {
            throw new LabConflictException(order.getId(), "concurrent modification");
        }
    }

    private void publishStatus(LabOrder order, String action, Map<String, Object> newState) {
        events.publishEvent(new LabOrderStatusChanged(requireTenant(), TenantContext.getActor(),
                order.getId(), action, Instant.now(), newState));
    }

    private static UUID requireTenant() {
        UUID tenantId = TenantContext.getTenant();
        if (tenantId == null) {
            throw new IllegalStateException("No tenant bound to the current request");
        }
        return tenantId;
    }
}
