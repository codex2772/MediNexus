package com.clinova.communication;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.clinova.AbstractPostgresIT;
import com.clinova.communication.MessagingService.SendLeadFollowUpCommand;
import com.clinova.lead.LeadService;
import com.clinova.lead.LeadService.CaptureLeadCommand;
import com.clinova.lead.LeadSource;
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
import org.springframework.test.context.TestPropertySource;

/**
 * New table, new proof (ADR-0018 §8) — the same raw-SQL, no-tenant-predicate isolation test every module
 * ships, run against {@code message_request}. Queries go through the least-privilege {@code clinova_app}
 * datasource, so only RLS can be doing the filtering. The opt-out columns added to {@code lead}/
 * {@code patient} inherit those tables' existing (already-proven) RLS.
 */
@TestPropertySource(properties = {
        "clinova.comm.send-window.start-hour=0",
        "clinova.comm.send-window.end-hour=24"
})
class CommunicationRlsIsolationTest extends AbstractPostgresIT {

    private static final UUID SYSTEM_ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000000");

    @Autowired
    private TenantProvisioningService tenants;
    @Autowired
    private LeadService leads;
    @Autowired
    private MessagingService messaging;
    @Autowired
    private DataSource dataSource;

    @Test
    void message_request_isolates_tenants_at_the_database() throws SQLException {
        UUID tenantA = UUID.randomUUID();
        UUID tenantB = UUID.randomUUID();
        tenants.createOrganization(tenantA, null, "Message Tenant A");
        tenants.createOrganization(tenantB, null, "Message Tenant B");

        UUID facilityId = UUID.randomUUID();
        UUID messageA;
        TenantContext.set(tenantA, SYSTEM_ACTOR);
        try {
            UUID leadId = leads.capture(new CaptureLeadCommand(LeadSource.REFERRAL, "Arjun Das",
                    "+919800000030", null, facilityId, null, null));
            messageA = messaging.sendLeadFollowUp(new SendLeadFollowUpCommand(leadId, MessageChannel.SMS, facilityId));
        } finally {
            TenantContext.clear();
        }

        assertThat(countMessageById(tenantB, messageA)).as("tenant B cannot see A's message").isZero();
        assertThat(countMessageById(tenantA, messageA)).as("tenant A sees its own message").isEqualTo(1);
        assertThat(updateMessageById(tenantB, messageA)).as("tenant B cannot UPDATE A's message").isZero();
        assertThatThrownBy(() -> insertMessageRow(tenantB, tenantA))
                .as("tenant B cannot INSERT a message owned by A — WITH CHECK violation")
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

    private long countMessageById(UUID scope, UUID messageId) throws SQLException {
        return asTenant(scope, c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT count(*) FROM message_request WHERE id = ?")) {
                ps.setObject(1, messageId);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getLong(1);
                }
            }
        });
    }

    private int updateMessageById(UUID scope, UUID messageId) throws SQLException {
        return asTenant(scope, c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE message_request SET status = 'FAILED' WHERE id = ?")) {
                ps.setObject(1, messageId);
                return ps.executeUpdate();
            }
        });
    }

    private void insertMessageRow(UUID scope, UUID rowTenant) throws SQLException {
        asTenant(scope, c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO message_request (id, tenant_id, recipient_type, recipient_id, channel, "
                            + "template_key, rendered_content, status, trigger_type) "
                            + "VALUES (?, ?, 'LEAD', ?, 'SMS', 'LEAD_FOLLOW_UP', 'x', 'QUEUED', 'MANUAL')")) {
                ps.setObject(1, UUID.randomUUID());
                ps.setObject(2, rowTenant);
                ps.setObject(3, UUID.randomUUID());
                return ps.executeUpdate();
            }
        });
    }
}
