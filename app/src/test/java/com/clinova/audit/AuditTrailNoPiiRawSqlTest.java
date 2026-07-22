package com.clinova.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.clinova.AbstractPostgresIT;
import com.clinova.encounter.EncounterService;
import com.clinova.encounter.EncounterService.CreateEncounterCommand;
import com.clinova.lead.LeadService;
import com.clinova.lead.LeadService.CaptureLeadCommand;
import com.clinova.lead.LeadSource;
import com.clinova.patient.PatientRegistrationService;
import com.clinova.patient.PatientRegistrationService.RegisterPatientCommand;
import com.clinova.shared.TenantContext;
import com.clinova.tenant.TenantProvisioningService;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Proves ADR-0021 at the source of truth (Step 5): after writes that include PII/PHI, NO plaintext value
 * appears in EITHER durable sink — {@code audit_log.new_state} (our listener) OR
 * {@code event_publication.serialized_event} (Spring Modulith serializes the whole event). Read via raw
 * SQL, bypassing application deserialization — the same standard as {@code FieldEncryptionRawSqlTest}.
 * Uses unique sentinel values so any occurrence anywhere is unambiguously our leak.
 */
class AuditTrailNoPiiRawSqlTest extends AbstractPostgresIT {

    private static final UUID SYSTEM_ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000000");

    private static final String PATIENT_NAME = "ZZNAMEZZ Patient";
    private static final String PATIENT_PHONE = "+918888800042";
    private static final String LEAD_NAME = "ZZLEADNAMEZZ Enquiry";
    private static final String NOTES = "ZZNOTESZZ secret symptom";
    private static final String DIAGNOSIS = "ZZDX999ZZ";
    private static final String RX = "ZZRXZZ tablet";
    private static final List<String> SENTINELS = List.of(
            "ZZNAMEZZ", "8888800042", "ZZLEADNAMEZZ", "ZZNOTESZZ", "ZZDX999ZZ", "ZZRXZZ");

    @Autowired
    private TenantProvisioningService tenants;
    @Autowired
    private PatientRegistrationService patients;
    @Autowired
    private LeadService leads;
    @Autowired
    private EncounterService encounters;
    @Autowired
    private DataSource dataSource;
    @Autowired
    private Flyway springFlyway;

    @Test
    void no_pii_plaintext_lands_in_audit_log_or_event_publication() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID facilityId = UUID.randomUUID();
        UUID patientId = UUID.randomUUID();
        tenants.createOrganization(tenantId, null, "Audit-PII Clinic");

        UUID encounterId;
        TenantContext.set(tenantId, SYSTEM_ACTOR);
        try {
            patients.register(new RegisterPatientCommand(
                    PATIENT_NAME, PATIENT_PHONE, "female", LocalDate.of(1991, 3, 3), facilityId));
            leads.capture(new CaptureLeadCommand(LeadSource.WEBSITE, LEAD_NAME, "+918888800043",
                    "zz@example.com", facilityId, null, null));
            encounterId = encounters.create(new CreateEncounterCommand(patientId, UUID.randomUUID(), facilityId,
                    null, null, null, null, null, null, null, NOTES, DIAGNOSIS, RX));
            encounters.complete(encounterId, facilityId);
        } finally {
            TenantContext.clear();
        }

        // Wait for the async audit writes, and for billing's async draft (which reads the decrypted
        // diagnosis in-flight) to have run — so every sink that could have leaked is populated.
        UUID eid = encounterId;
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            assertThat(auditActions(tenantId)).contains("PATIENT_REGISTERED", "LEAD_CAPTURED", "ENCOUNTER_COMPLETED");
            assertThat(invoiceExistsForEncounter(tenantId, eid)).as("billing drafted (async consumer ran)").isTrue();
        });

        // audit_log.new_state — no sentinel anywhere in this tenant's audit rows
        List<String> auditStates = auditNewStates(tenantId);
        assertThat(auditStates).as("audit rows exist (writes were audited)").isNotEmpty();
        for (String state : auditStates) {
            for (String sentinel : SENTINELS) {
                assertThat(state).as("audit_log.new_state must not contain PII %s", sentinel).doesNotContain(sentinel);
            }
        }

        // event_publication.serialized_event — no sentinel anywhere (the serialized event object itself)
        for (String sentinel : SENTINELS) {
            assertThat(eventPublicationMatches(sentinel))
                    .as("event_publication.serialized_event must not contain PII %s", sentinel).isZero();
        }
    }

    private List<String> auditActions(UUID tenant) throws Exception {
        return appScoped(tenant, "SELECT action FROM audit_log WHERE tenant_id = ?", tenant, rs -> {
            List<String> out = new ArrayList<>();
            while (rs.next()) {
                out.add(rs.getString(1));
            }
            return out;
        });
    }

    private List<String> auditNewStates(UUID tenant) throws Exception {
        return appScoped(tenant, "SELECT coalesce(new_state::text, '') FROM audit_log WHERE tenant_id = ?", tenant, rs -> {
            List<String> out = new ArrayList<>();
            while (rs.next()) {
                out.add(rs.getString(1));
            }
            return out;
        });
    }

    private boolean invoiceExistsForEncounter(UUID tenant, UUID encounterId) throws Exception {
        return appScoped(tenant, "SELECT count(*) FROM invoice WHERE encounter_id = ?", encounterId, rs -> {
            rs.next();
            return rs.getLong(1) > 0;
        });
    }

    /** event_publication is framework infra (no RLS) — read via the owner datasource. */
    private long eventPublicationMatches(String sentinel) throws Exception {
        DataSource owner = springFlyway.getConfiguration().getDataSource();
        try (Connection c = owner.getConnection();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT count(*) FROM event_publication WHERE serialized_event LIKE ?")) {
            ps.setString(1, "%" + sentinel + "%");
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    private interface RowFn<T> {
        T apply(ResultSet rs) throws Exception;
    }

    private <T> T appScoped(UUID tenant, String sql, UUID param, RowFn<T> fn) throws Exception {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            try (PreparedStatement set = c.prepareStatement("SELECT set_config('app.current_tenant', ?, true)")) {
                set.setString(1, tenant.toString());
                set.execute();
            }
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
}
