package com.clinova.lab;

import com.clinova.lab.LabExceptions.InvalidLabRequestException;
import com.clinova.shared.TenantContext;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Lab catalog (ADR-0026 §2) — orderable tests are tenant-level catalog data. Diagnostic services default to
 * <b>EXEMPT</b> (ADR-0026 §5), the contrast with Pharmacy's TAXABLE medicines; the rate/HSN/category are
 * CA-review placeholders (blocker A1). Managed by LAB_TECHNICIAN/ORGADMIN via {@code canManageLabFulfilment}.
 */
@Service
public class LabCatalogService {

    public record AddTestCommand(String name, String specimenType, String hsnSacCode, int gstRatePercent,
                                 boolean taxable, long unitPricePaise) {
    }

    private final LabTestRepository tests;
    private final ApplicationEventPublisher events;

    public LabCatalogService(LabTestRepository tests, ApplicationEventPublisher events) {
        this.tests = tests;
        this.events = events;
    }

    @Transactional
    public UUID addTest(AddTestCommand command) {
        UUID tenantId = requireTenant();
        UUID actor = TenantContext.getActor();
        if (command.name() == null || command.name().isBlank()) {
            throw new InvalidLabRequestException("test name is required");
        }
        if (command.unitPricePaise() < 0) {
            throw new InvalidLabRequestException("unit price must not be negative");
        }
        UUID id = UUID.randomUUID();
        tests.save(new LabTest(id, tenantId, command.name(), command.specimenType(), command.hsnSacCode(),
                command.gstRatePercent(), command.taxable(), command.unitPricePaise()));
        events.publishEvent(new LabTestAdded(tenantId, actor, id, command.name(), Instant.now(),
                Map.of("name", command.name(), "taxable", command.taxable(),
                        "gstRatePercent", command.gstRatePercent(), "unitPricePaise", command.unitPricePaise())));
        return id;
    }

    private static UUID requireTenant() {
        UUID tenantId = TenantContext.getTenant();
        if (tenantId == null) {
            throw new IllegalStateException("No tenant bound to the current request");
        }
        return tenantId;
    }
}
