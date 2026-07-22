package com.clinova.communication;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.clinova.AbstractPostgresIT;
import com.clinova.communication.CommunicationExceptions.RecipientOptedOutException;
import com.clinova.communication.MessagingService.SendLeadFollowUpCommand;
import com.clinova.consent.CapturedVia;
import com.clinova.consent.ConsentPurpose;
import com.clinova.consent.ConsentService;
import com.clinova.consent.ConsentService.WithdrawConsentCommand;
import com.clinova.consent.ConsentSubjectType;
import com.clinova.lead.LeadService;
import com.clinova.lead.LeadService.CaptureLeadCommand;
import com.clinova.lead.LeadSource;
import com.clinova.shared.TenantContext;
import com.clinova.tenant.TenantProvisioningService;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Duration;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/**
 * Manual Lead follow-up (ADR-0018 §3): sending a real message must (a) reuse the Lead's contact log
 * rather than duplicate it, (b) land a SENT {@code message_request}, (c) be audited on the Modulith
 * rail, and (d) be suppressed when the recipient has opted out. Send window is opened all-day so the
 * test asserts messaging behaviour, not the wall clock (the window itself is proven in
 * {@link SendWindowGuardTest}).
 */
@TestPropertySource(properties = {
        "clinova.comm.send-window.start-hour=0",
        "clinova.comm.send-window.end-hour=24"
})
class ManualFollowUpIntegrationTest extends AbstractPostgresIT {

    private static final UUID SYSTEM_ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000000");

    @Autowired
    private TenantProvisioningService tenants;
    @Autowired
    private LeadService leads;
    @Autowired
    private ConsentService consents;
    @Autowired
    private MessagingService messaging;
    @Autowired
    private DataSource dataSource;

    @Test
    void sending_a_follow_up_records_message_contact_log_and_audit() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID facilityId = UUID.randomUUID();
        tenants.createOrganization(tenantId, null, "Follow-up Clinic");

        UUID leadId;
        UUID messageId;
        TenantContext.set(tenantId, SYSTEM_ACTOR);
        try {
            leadId = leads.capture(new CaptureLeadCommand(LeadSource.WEBSITE, "Ravi Kumar",
                    "+919800000010", null, facilityId, null, null));
            messageId = messaging.sendLeadFollowUp(
                    new SendLeadFollowUpCommand(leadId, MessageChannel.SMS, facilityId));
        } finally {
            TenantContext.clear();
        }

        assertThat(messageStatus(tenantId, messageId)).as("message persisted as SENT").isEqualTo("SENT");
        assertThat(contactLogCount(tenantId, leadId)).as("reused the lead contact log").isEqualTo(1);

        UUID mid = messageId;
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(auditCount(tenantId, mid, "MESSAGE_SENT")).as("send audited").isEqualTo(1));
    }

    @Test
    void an_opted_out_lead_is_suppressed_with_no_message() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID facilityId = UUID.randomUUID();
        tenants.createOrganization(tenantId, null, "Opt-out Clinic");

        TenantContext.set(tenantId, SYSTEM_ACTOR);
        try {
            UUID leadId = leads.capture(new CaptureLeadCommand(LeadSource.CAMPAIGN, "Meera Nair",
                    "+919800000011", null, facilityId, null, null));
            // Real consent state now: withdraw MARKETING consent for this lead (replaces do_not_contact).
            consents.withdraw(new WithdrawConsentCommand(ConsentSubjectType.LEAD, leadId,
                    ConsentPurpose.MARKETING_COMMUNICATION, CapturedVia.RECEPTION_VERBAL, null, facilityId));

            assertThatThrownBy(() -> messaging.sendLeadFollowUp(
                    new SendLeadFollowUpCommand(leadId, MessageChannel.SMS, facilityId)))
                    .as("opted-out lead is not messaged")
                    .isInstanceOf(RecipientOptedOutException.class);

            assertThat(messageCountForRecipient(tenantId, leadId)).as("no message row created").isZero();
        } finally {
            TenantContext.clear();
        }
    }

    private String messageStatus(UUID tenant, UUID messageId) throws Exception {
        return query(tenant, "SELECT status FROM message_request WHERE id = ?", messageId,
                rs -> rs.next() ? rs.getString(1) : null);
    }

    private long contactLogCount(UUID tenant, UUID leadId) throws Exception {
        return query(tenant, "SELECT count(*) FROM lead_contact_log WHERE lead_id = ?", leadId, rs -> {
            rs.next();
            return rs.getLong(1);
        });
    }

    private long messageCountForRecipient(UUID tenant, UUID recipientId) throws Exception {
        return query(tenant, "SELECT count(*) FROM message_request WHERE recipient_id = ?", recipientId, rs -> {
            rs.next();
            return rs.getLong(1);
        });
    }

    private long auditCount(UUID tenant, UUID entityId, String action) throws Exception {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            setTenant(c, tenant);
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

    private interface RowFn<T> {
        T apply(ResultSet rs) throws Exception;
    }

    private <T> T query(UUID tenant, String sql, UUID param, RowFn<T> fn) throws Exception {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            setTenant(c, tenant);
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                ps.setObject(1, param);
                try (ResultSet rs = ps.executeQuery()) {
                    T out = fn.apply(rs);
                    c.rollback();
                    return out;
                }
            }
        }
    }

    private void setTenant(Connection c, UUID tenant) throws Exception {
        try (PreparedStatement ps = c.prepareStatement("SELECT set_config('app.current_tenant', ?, true)")) {
            ps.setString(1, tenant.toString());
            ps.execute();
        }
    }
}
