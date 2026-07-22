package com.clinova.scheduling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.clinova.AbstractPostgresIT;
import com.clinova.scheduling.AvailabilityService.OpenSlotCommand;
import com.clinova.scheduling.ProviderService.RegisterProviderCommand;
import com.clinova.shared.TenantContext;
import com.clinova.tenant.TenantProvisioningService;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * New tables need their own proof (Step 6) — we don't rely on "RLS was proven once." Same raw-SQL,
 * no-tenant-predicate isolation test from the spine, run against {@code appointment_slot} and
 * {@code schedule_provider}. Queries go through the least-privilege {@code clinova_app} datasource, so
 * only RLS can be doing the filtering.
 */
class SlotRlsIsolationTest extends AbstractPostgresIT {

    private static final UUID SYSTEM_ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000000");

    @Autowired
    private TenantProvisioningService tenants;
    @Autowired
    private AvailabilityService availability;
    @Autowired
    private ProviderService providers;
    @Autowired
    private DataSource dataSource;

    @Test
    void scheduling_tables_isolate_tenants_at_the_database() throws SQLException {
        UUID tenantA = UUID.randomUUID();
        UUID tenantB = UUID.randomUUID();
        tenants.createOrganization(tenantA, null, "Sched Tenant A");
        tenants.createOrganization(tenantB, null, "Sched Tenant B");

        UUID providerUserId = UUID.randomUUID();
        UUID facilityId = UUID.randomUUID();
        UUID slotA;
        TenantContext.set(tenantA, SYSTEM_ACTOR);
        try {
            providers.registerProvider(new RegisterProviderCommand(providerUserId, "Dermatology", 15));
            slotA = availability.openSlot(new OpenSlotCommand(providerUserId, facilityId, null,
                    Instant.parse("2026-09-01T09:00:00Z"), Instant.parse("2026-09-01T09:15:00Z")));
        } finally {
            TenantContext.clear();
        }

        // READ isolation — no tenant_id predicate in the SQL; only RLS can hide the row.
        assertThat(countSlotById(tenantB, slotA)).as("tenant B cannot see A's slot").isZero();
        assertThat(countSlotById(tenantA, slotA)).as("tenant A sees its own slot").isEqualTo(1);
        assertThat(countProviders(tenantB)).as("tenant B sees none of A's providers").isZero();
        assertThat(countProviders(tenantA)).as("tenant A sees its provider").isEqualTo(1);

        // WRITE isolation
        assertThat(updateSlotStateById(tenantB, slotA)).as("tenant B cannot UPDATE A's slot").isZero();
        assertThatThrownBy(() -> insertSlotRow(tenantB, tenantA))
                .as("tenant B cannot INSERT a slot owned by A — WITH CHECK violation")
                .isInstanceOf(SQLException.class);
    }

    private interface Work<T> {
        T run(Connection c) throws SQLException;
    }

    private <T> T asTenant(UUID tenant, Work<T> work) throws SQLException {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            try (PreparedStatement ps = c.prepareStatement("SELECT set_config('app.current_tenant', ?, true)")) {
                ps.setString(1, tenant.toString());
                ps.execute();
            }
            try {
                return work.run(c);
            } finally {
                c.rollback();
            }
        }
    }

    private long countSlotById(UUID scope, UUID slotId) throws SQLException {
        return asTenant(scope, c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT count(*) FROM appointment_slot WHERE id = ?")) {
                ps.setObject(1, slotId);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getLong(1);
                }
            }
        });
    }

    private long countProviders(UUID scope) throws SQLException {
        return asTenant(scope, c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT count(*) FROM schedule_provider")) {
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getLong(1);
                }
            }
        });
    }

    private int updateSlotStateById(UUID scope, UUID slotId) throws SQLException {
        return asTenant(scope, c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE appointment_slot SET state = 'BOOKED' WHERE id = ?")) {
                ps.setObject(1, slotId);
                return ps.executeUpdate();
            }
        });
    }

    private void insertSlotRow(UUID scope, UUID rowTenant) throws SQLException {
        asTenant(scope, c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO appointment_slot (id, tenant_id, provider_user_id, facility_id, start_at, end_at, state) "
                            + "VALUES (?, ?, ?, ?, now(), now(), 'OPEN')")) {
                ps.setObject(1, UUID.randomUUID());
                ps.setObject(2, rowTenant);
                ps.setObject(3, UUID.randomUUID());
                ps.setObject(4, UUID.randomUUID());
                return ps.executeUpdate();
            }
        });
    }
}
