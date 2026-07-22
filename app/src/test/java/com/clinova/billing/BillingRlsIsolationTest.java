package com.clinova.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.clinova.AbstractPostgresIT;
import com.clinova.encounter.EncounterService;
import com.clinova.encounter.EncounterService.CreateEncounterCommand;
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
 * New tables, new proof (Step 7): raw-SQL, no-tenant-predicate isolation on {@code invoice},
 * {@code invoice_line_item}, and {@code payment}. The invoice is produced through the real
 * encounter → billing path (synchronously here), then probed at the DB layer.
 */
class BillingRlsIsolationTest extends AbstractPostgresIT {

    private static final UUID SYSTEM_ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000000");

    @Autowired
    private TenantProvisioningService tenants;
    @Autowired
    private EncounterService encounters;
    @Autowired
    private InvoiceService invoices;
    @Autowired
    private DataSource dataSource;

    @Test
    void billing_tables_isolate_tenants_at_the_database() throws SQLException {
        UUID tenantA = UUID.randomUUID();
        UUID tenantB = UUID.randomUUID();
        tenants.createOrganization(tenantA, null, "Bill Tenant A");
        tenants.createOrganization(tenantB, null, "Bill Tenant B");

        UUID facilityId = UUID.randomUUID();
        TenantContext.set(tenantA, SYSTEM_ACTOR);
        UUID encounterId;
        try {
            encounterId = encounters.create(new CreateEncounterCommand(UUID.randomUUID(), UUID.randomUUID(),
                    facilityId, null, null, null, null, null, null, null, "notes", "J06.9", "rx"));
            invoices.createDraftFromEncounter(encounterId); // billing -> encounter read + invoice write
        } finally {
            TenantContext.clear();
        }
        UUID invoiceId = invoiceIdByEncounter(tenantA, encounterId);

        // invoice read + write isolation
        assertThat(countInvoiceById(tenantB, invoiceId)).as("tenant B cannot see A's invoice").isZero();
        assertThat(countInvoiceById(tenantA, invoiceId)).as("tenant A sees its own invoice").isEqualTo(1);
        assertThat(updateInvoiceStatus(tenantB, invoiceId)).as("tenant B cannot UPDATE A's invoice").isZero();
        assertThatThrownBy(() -> insertInvoiceRow(tenantB, tenantA))
                .as("tenant B cannot INSERT an invoice owned by A").isInstanceOf(SQLException.class);

        // line item read isolation
        assertThat(countLineItems(tenantB, invoiceId)).as("tenant B sees none of A's line items").isZero();
        assertThat(countLineItems(tenantA, invoiceId)).as("tenant A sees its consultation line").isEqualTo(1);

        // payment write isolation
        assertThatThrownBy(() -> insertPaymentRow(tenantB, tenantA, invoiceId))
                .as("tenant B cannot INSERT a payment owned by A").isInstanceOf(SQLException.class);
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

    private UUID invoiceIdByEncounter(UUID scope, UUID encounterId) throws SQLException {
        return asTenant(scope, c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT id FROM invoice WHERE encounter_id = ?")) {
                ps.setObject(1, encounterId);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getObject("id", UUID.class);
                }
            }
        });
    }

    private long countInvoiceById(UUID scope, UUID id) throws SQLException {
        return asTenant(scope, c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT count(*) FROM invoice WHERE id = ?")) {
                ps.setObject(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getLong(1);
                }
            }
        });
    }

    private long countLineItems(UUID scope, UUID invoiceId) throws SQLException {
        return asTenant(scope, c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT count(*) FROM invoice_line_item WHERE invoice_id = ?")) {
                ps.setObject(1, invoiceId);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getLong(1);
                }
            }
        });
    }

    private int updateInvoiceStatus(UUID scope, UUID id) throws SQLException {
        return asTenant(scope, c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE invoice SET status = 'CANCELLED' WHERE id = ?")) {
                ps.setObject(1, id);
                return ps.executeUpdate();
            }
        });
    }

    private void insertInvoiceRow(UUID scope, UUID rowTenant) throws SQLException {
        asTenant(scope, c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO invoice (id, tenant_id, patient_id, facility_id, status, currency) "
                            + "VALUES (?, ?, ?, ?, 'DRAFT', 'INR')")) {
                ps.setObject(1, UUID.randomUUID());
                ps.setObject(2, rowTenant);
                ps.setObject(3, UUID.randomUUID());
                ps.setObject(4, UUID.randomUUID());
                return ps.executeUpdate();
            }
        });
    }

    private void insertPaymentRow(UUID scope, UUID rowTenant, UUID invoiceId) throws SQLException {
        asTenant(scope, c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO payment (id, tenant_id, invoice_id, amount_paise, method) VALUES (?, ?, ?, 100, 'CASH')")) {
                ps.setObject(1, UUID.randomUUID());
                ps.setObject(2, rowTenant);
                ps.setObject(3, invoiceId);
                return ps.executeUpdate();
            }
        });
    }
}
