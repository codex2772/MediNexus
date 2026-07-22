package com.clinova.encounter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.clinova.AbstractPostgresIT;
import com.clinova.encounter.EncounterService.CreateEncounterCommand;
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
 * Audit-on-read for clinical data (ADR-0020 §5): viewing an Encounter's clinical record emits a
 * {@code CLINICAL_RECORD_VIEWED} audit row on the same rail as writes. This is what answers "who looked at
 * this patient's record, and when" — proven, not asserted. Scoped to the clinical-detail view only.
 */
class ClinicalReadAuditTest extends AbstractPostgresIT {

    private static final UUID SYSTEM_ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000000");

    @Autowired
    private TenantProvisioningService tenants;
    @Autowired
    private EncounterService encounters;
    @Autowired
    private DataSource dataSource;

    @Test
    void viewing_a_clinical_record_is_audited() {
        UUID tenantId = UUID.randomUUID();
        UUID facilityId = UUID.randomUUID();
        UUID patientId = UUID.randomUUID();
        tenants.createOrganization(tenantId, null, "Read-Audit Clinic");

        UUID encounterId;
        TenantContext.set(tenantId, SYSTEM_ACTOR);
        try {
            encounterId = encounters.create(new CreateEncounterCommand(patientId, UUID.randomUUID(), facilityId,
                    null, null, null, null, null, null, null, "headache", "R51", "ibuprofen"));

            EncounterClinicalRecord view = encounters.viewClinicalRecord(encounterId, facilityId);
            assertThat(view.clinicalNotes()).as("view returns decrypted detail").isEqualTo("headache");
            assertThat(view.prescription()).isEqualTo("ibuprofen");
        } finally {
            TenantContext.clear();
        }

        UUID eid = encounterId;
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(auditCount(tenantId, eid, "CLINICAL_RECORD_VIEWED"))
                        .as("the read was audited").isEqualTo(1));
    }

    private long auditCount(UUID tenant, UUID entityId, String action) throws Exception {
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
