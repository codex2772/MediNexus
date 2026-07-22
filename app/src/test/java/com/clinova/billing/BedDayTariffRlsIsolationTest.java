package com.clinova.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.clinova.AbstractPostgresIT;
import com.clinova.billing.TariffService.SetTariffCommand;
import com.clinova.ipd.WardType;
import com.clinova.shared.TenantContext;
import com.clinova.tenant.TenantProvisioningService;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * New table, new proof (ADR-0024 Step 7) — the raw-SQL, no-tenant-predicate isolation test on
 * {@code bed_day_tariff}. (The inpatient invoice↔admission link lives on the already-RLS-protected
 * {@code invoice} row, so it inherits that isolation.)
 */
class BedDayTariffRlsIsolationTest extends AbstractPostgresIT {

    private static final UUID SYSTEM_ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000000");

    @Autowired private TenantProvisioningService tenants;
    @Autowired private TariffService tariffs;
    @Autowired private DataSource dataSource;

    @Test
    void bed_day_tariff_isolates_tenants_at_the_database() throws Exception {
        UUID tenantA = UUID.randomUUID();
        UUID tenantB = UUID.randomUUID();
        tenants.createOrganization(tenantA, null, "Tariff Tenant A");
        tenants.createOrganization(tenantB, null, "Tariff Tenant B");

        UUID facilityId = UUID.randomUUID();
        UUID tariffId;
        TenantContext.set(tenantA, SYSTEM_ACTOR);
        try {
            tariffId = tariffs.setTariff(new SetTariffCommand(facilityId, WardType.ICU, 800_000, "996311",
                    TaxCategory.TAXABLE, 12));
        } finally {
            TenantContext.clear();
        }

        assertThat(countById(tenantB, tariffId)).as("tenant B cannot see A's tariff").isZero();
        assertThat(countById(tenantA, tariffId)).as("tenant A sees its own").isEqualTo(1);
        assertThat(updateById(tenantB, tariffId)).as("tenant B cannot UPDATE A's tariff").isZero();
        assertThatThrownBy(() -> insertOwnedBy(tenantB, tenantA))
                .as("WITH CHECK violation").isInstanceOf(SQLException.class);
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

    private long countById(UUID scope, UUID id) throws SQLException {
        return asTenant(scope, c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT count(*) FROM bed_day_tariff WHERE id = ?")) {
                ps.setObject(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getLong(1);
                }
            }
        });
    }

    private int updateById(UUID scope, UUID id) throws SQLException {
        return asTenant(scope, c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE bed_day_tariff SET rate_paise = 1 WHERE id = ?")) {
                ps.setObject(1, id);
                return ps.executeUpdate();
            }
        });
    }

    private void insertOwnedBy(UUID scope, UUID rowTenant) throws SQLException {
        asTenant(scope, c -> {
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO bed_day_tariff "
                    + "(id, tenant_id, facility_id, ward_type, rate_paise, tax_category, gst_rate_percent) "
                    + "VALUES (?, ?, ?, 'ICU', 1, 'TAXABLE', 12)")) {
                ps.setObject(1, UUID.randomUUID());
                ps.setObject(2, rowTenant);
                ps.setObject(3, UUID.randomUUID());
                return ps.executeUpdate();
            }
        });
    }
}
