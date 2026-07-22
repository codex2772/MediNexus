package com.clinova.scheduling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.clinova.AbstractPostgresIT;
import com.clinova.scheduling.AvailabilityService.OpenSlotCommand;
import com.clinova.scheduling.ProviderService.RegisterProviderCommand;
import com.clinova.shared.TenantContext;
import com.clinova.tenant.TenantProvisioningService;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Closes the gap flagged last session (Step 1): provider registration and slot creation now emit audit
 * events through the same Modulith rail as {@code AppointmentBooked}. Proven, not asserted — after each
 * write, the audit row must land.
 */
class SchedulingAuditTest extends AbstractPostgresIT {

    private static final UUID SYSTEM_ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000000");

    @Autowired
    private TenantProvisioningService tenants;
    @Autowired
    private ProviderService providers;
    @Autowired
    private AvailabilityService availability;
    @Autowired
    private DataSource dataSource;

    @Test
    void provider_registration_and_slot_creation_are_audited() {
        UUID tenantId = UUID.randomUUID();
        tenants.createOrganization(tenantId, null, "Sched Audit Clinic");

        UUID doctorId = UUID.randomUUID();
        UUID facilityId = UUID.randomUUID();
        UUID[] captured = new UUID[2];
        TenantContext.set(tenantId, SYSTEM_ACTOR);
        try {
            captured[0] = providers.registerProvider(new RegisterProviderCommand(doctorId, "Cardiology", 20));
            captured[1] = availability.openSlot(new OpenSlotCommand(doctorId, facilityId, null,
                    Instant.parse("2026-09-02T10:00:00Z"), Instant.parse("2026-09-02T10:20:00Z")));
        } finally {
            TenantContext.clear();
        }
        UUID providerId = captured[0];
        UUID slotId = captured[1];

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            assertThat(countAudit(tenantId, providerId, "PROVIDER_REGISTERED"))
                    .as("provider registration audited").isEqualTo(1);
            assertThat(countAudit(tenantId, slotId, "SLOT_CREATED"))
                    .as("slot creation audited").isEqualTo(1);
        });
    }

    private long countAudit(UUID tenant, UUID entityId, String action) throws Exception {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            try (PreparedStatement set = c.prepareStatement("SELECT set_config('app.current_tenant', ?, true)")) {
                set.setString(1, tenant.toString());
                set.execute();
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT count(*) FROM audit_log WHERE entity_id = ? AND action = ?")) {
                ps.setObject(1, entityId);
                ps.setString(2, action);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    long n = rs.getLong(1);
                    c.rollback();
                    return n;
                }
            }
        }
    }
}
