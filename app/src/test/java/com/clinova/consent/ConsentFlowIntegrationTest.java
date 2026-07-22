package com.clinova.consent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.clinova.AbstractPostgresIT;
import com.clinova.consent.ConsentService.CaptureConsentCommand;
import com.clinova.consent.ConsentService.WithdrawConsentCommand;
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

/**
 * Consent capture/withdrawal (ADR-0019): the derive-latest semantics, preserved append-only history, the
 * purpose separation that is the whole point of the module, and the audit trail — which here is close to
 * the actual DPDP compliance evidence, so it is proven, not assumed (Step 6).
 */
class ConsentFlowIntegrationTest extends AbstractPostgresIT {

    private static final UUID SYSTEM_ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000000");

    @Autowired
    private TenantProvisioningService tenants;
    @Autowired
    private ConsentService consent;
    @Autowired
    private ConsentDirectory directory;
    @Autowired
    private DataSource dataSource;

    @Test
    void grant_withdraw_regrant_derives_latest_keeps_history_and_audits_each_write() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID facilityId = UUID.randomUUID();
        UUID patientId = UUID.randomUUID();
        tenants.createOrganization(tenantId, null, "Consent Clinic");

        TenantContext.set(tenantId, SYSTEM_ACTOR);
        try {
            // Absent record → permitted (opt-out-preserving default, ADR-0019).
            assertThat(directory.mayContact(ConsentSubjectType.PATIENT, patientId, ConsentPurpose.MARKETING_COMMUNICATION))
                    .as("no record → may contact").isTrue();

            UUID grantId = consent.capture(new CaptureConsentCommand(ConsentSubjectType.PATIENT, patientId,
                    ConsentPurpose.MARKETING_COMMUNICATION, CapturedVia.DIGITAL_FORM, "v1-2026-07", facilityId));
            assertThat(directory.mayContact(ConsentSubjectType.PATIENT, patientId, ConsentPurpose.MARKETING_COMMUNICATION))
                    .as("after GRANT → may contact").isTrue();

            UUID withdrawId = consent.withdraw(new WithdrawConsentCommand(ConsentSubjectType.PATIENT, patientId,
                    ConsentPurpose.MARKETING_COMMUNICATION, CapturedVia.RECEPTION_VERBAL, null, facilityId));
            assertThat(directory.mayContact(ConsentSubjectType.PATIENT, patientId, ConsentPurpose.MARKETING_COMMUNICATION))
                    .as("latest is WITHDRAWN → may NOT contact").isFalse();

            // Re-grant: latest wins again — proves derive-latest, not a stuck boolean.
            consent.capture(new CaptureConsentCommand(ConsentSubjectType.PATIENT, patientId,
                    ConsentPurpose.MARKETING_COMMUNICATION, CapturedVia.WHATSAPP_OPT_IN, null, facilityId));
            assertThat(directory.mayContact(ConsentSubjectType.PATIENT, patientId, ConsentPurpose.MARKETING_COMMUNICATION))
                    .as("re-GRANT → may contact again").isTrue();

            // Purpose separation: withdrawing MARKETING never touched TREATMENT.
            assertThat(directory.mayContact(ConsentSubjectType.PATIENT, patientId, ConsentPurpose.TREATMENT_COMMUNICATION))
                    .as("TREATMENT untouched by MARKETING withdrawal").isTrue();

            // History preserved (append-only): three MARKETING records survive, nothing overwritten.
            assertThat(marketingRecordCount(tenantId, patientId)).as("append-only history kept").isEqualTo(3);

            // Audit is the compliance evidence — every write landed on the rail.
            await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
                assertThat(auditCount(tenantId, grantId, "CONSENT_GRANTED")).as("grant audited").isEqualTo(1);
                assertThat(auditCount(tenantId, withdrawId, "CONSENT_WITHDRAWN")).as("withdrawal audited").isEqualTo(1);
            });
        } finally {
            TenantContext.clear();
        }
    }

    private long marketingRecordCount(UUID tenant, UUID subjectId) throws Exception {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            setTenant(c, tenant);
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT count(*) FROM consent_record WHERE subject_id = ? AND purpose = 'MARKETING_COMMUNICATION'")) {
                ps.setObject(1, subjectId);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    long n = rs.getLong(1);
                    c.rollback();
                    return n;
                }
            }
        }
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

    private void setTenant(Connection c, UUID tenant) throws Exception {
        try (PreparedStatement ps = c.prepareStatement("SELECT set_config('app.current_tenant', ?, true)")) {
            ps.setString(1, tenant.toString());
            ps.execute();
        }
    }
}
