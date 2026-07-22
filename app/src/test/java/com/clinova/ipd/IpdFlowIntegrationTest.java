package com.clinova.ipd;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.clinova.AbstractPostgresIT;
import com.clinova.ipd.AdmissionService.AdmitCommand;
import com.clinova.ipd.AdmissionService.DischargeCommand;
import com.clinova.ipd.AdmissionService.TransferCommand;
import com.clinova.ipd.IpdExceptions.AdmissionNotActiveException;
import com.clinova.ipd.WardBedService.CreateBedCommand;
import com.clinova.ipd.WardBedService.CreateWardCommand;
import com.clinova.patient.PatientRegistrationService;
import com.clinova.patient.PatientRegistrationService.RegisterPatientCommand;
import com.clinova.iam.UserProvisioningService;
import com.clinova.shared.TenantContext;
import com.clinova.tenant.FacilityService;
import com.clinova.tenant.FacilityService.RegisterFacilityCommand;
import com.clinova.tenant.TenantProvisioningService;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Duration;
import java.time.LocalDate;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * IPD occupancy happy path (ADR-0023): admit → transfer → discharge, plus the immutability constraint,
 * the encrypted admission reason (ADR-0020), the reason NOT leaking into the audit (ADR-0021), and full
 * audit coverage (Step 7). Proven, not asserted.
 */
class IpdFlowIntegrationTest extends AbstractPostgresIT {

    private static final UUID SYSTEM_ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000000");
    private static final String REASON = "ZZSECRETDIAGNOSISZZ acute observation";

    @Autowired private TenantProvisioningService tenants;
    @Autowired private FacilityService facilities;
    @Autowired private PatientRegistrationService patients;
    @Autowired private UserProvisioningService users;
    @Autowired private WardBedService wardBed;
    @Autowired private AdmissionService admissions;
    @Autowired private DataSource dataSource;

    @Test
    void admit_transfer_discharge_with_encrypted_reason_and_full_audit() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID facilityId = UUID.randomUUID();
        tenants.createOrganization(tenantId, null, "IPD Hospital");

        UUID wardId;
        UUID bed1;
        UUID bed2;
        UUID admissionId;
        UUID patientId;
        UUID doctorId = UUID.randomUUID();
        TenantContext.set(tenantId, SYSTEM_ACTOR);
        try {
            facilities.registerFacility(new RegisterFacilityCommand(facilityId, "Main", "27AAAAA0000A1Z5",
                    "IPD Hospital Pvt Ltd", "1 Health Rd", "27"));
            patientId = patients.register(new RegisterPatientCommand("Ramesh Patient", "+919800000501",
                    "male", LocalDate.of(1970, 1, 1), facilityId)).getId();
            users.createUser(doctorId, tenantId, facilityId, null, "dr@ipd.test", "Dr IPD", "Doctor",
                    "pw", SYSTEM_ACTOR);
            wardId = wardBed.createWard(new CreateWardCommand(facilityId, null, "Ward A", WardType.GENERAL));
            bed1 = wardBed.createBed(new CreateBedCommand(wardId, "A-101", facilityId));
            bed2 = wardBed.createBed(new CreateBedCommand(wardId, "A-102", facilityId));

            admissionId = admissions.admit(new AdmitCommand(patientId, doctorId, bed1, facilityId, REASON));
        } finally {
            TenantContext.clear();
        }

        // admitted: bed1 OCCUPIED, one open assignment, reason encrypted at rest
        assertThat(bedState(tenantId, bed1)).isEqualTo("OCCUPIED");
        assertThat(admissionStatus(tenantId, admissionId)).isEqualTo("ADMITTED");
        assertThat(openAssignmentCount(tenantId, bed1)).isEqualTo(1);
        assertThat(rawReason(tenantId, admissionId)).as("admission reason encrypted at rest")
                .startsWith("enc:").doesNotContain("SECRETDIAGNOSIS");

        // transfer bed1 -> bed2
        TenantContext.set(tenantId, SYSTEM_ACTOR);
        try {
            admissions.transfer(new TransferCommand(admissionId, bed2, facilityId));
        } finally {
            TenantContext.clear();
        }
        assertThat(bedState(tenantId, bed1)).as("source now vacant").isEqualTo("VACANT");
        assertThat(bedState(tenantId, bed2)).as("target now occupied").isEqualTo("OCCUPIED");
        assertThat(openAssignmentCount(tenantId, bed1)).isZero();
        assertThat(openAssignmentCount(tenantId, bed2)).isEqualTo(1);
        assertThat(currentBed(tenantId, admissionId)).isEqualTo(bed2);

        // discharge
        TenantContext.set(tenantId, SYSTEM_ACTOR);
        try {
            admissions.discharge(new DischargeCommand(admissionId, facilityId));
        } finally {
            TenantContext.clear();
        }
        assertThat(admissionStatus(tenantId, admissionId)).isEqualTo("DISCHARGED");
        assertThat(bedState(tenantId, bed2)).as("bed vacated on discharge").isEqualTo("VACANT");
        assertThat(openAssignmentCount(tenantId, bed2)).isZero();

        // immutable once discharged
        TenantContext.set(tenantId, SYSTEM_ACTOR);
        try {
            assertThatThrownBy(() -> admissions.discharge(new DischargeCommand(admissionId, facilityId)))
                    .as("cannot re-discharge").isInstanceOf(AdmissionNotActiveException.class);
            assertThatThrownBy(() -> admissions.transfer(new TransferCommand(admissionId, bed1, facilityId)))
                    .as("cannot transfer a discharged admission").isInstanceOf(AdmissionNotActiveException.class);
        } finally {
            TenantContext.clear();
        }

        // audit: every write rode the rail, and the reason is NOT in the admission audit snapshot
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            assertThat(auditCount(tenantId, wardId, "WARD_CREATED")).isEqualTo(1);
            assertThat(auditCount(tenantId, bed1, "BED_CREATED")).isEqualTo(1);
            assertThat(auditCount(tenantId, admissionId, "PATIENT_ADMITTED")).isEqualTo(1);
            assertThat(auditCount(tenantId, admissionId, "PATIENT_TRANSFERRED")).isEqualTo(1);
            assertThat(auditCount(tenantId, admissionId, "PATIENT_DISCHARGED")).isEqualTo(1);
        });
        assertThat(admittedAuditState(tenantId, admissionId)).doesNotContain("SECRETDIAGNOSIS");
    }

    private String bedState(UUID t, UUID id) throws Exception {
        return str(t, "SELECT state FROM bed WHERE id = ?", id);
    }

    private String admissionStatus(UUID t, UUID id) throws Exception {
        return str(t, "SELECT status FROM admission WHERE id = ?", id);
    }

    private String rawReason(UUID t, UUID id) throws Exception {
        return str(t, "SELECT admission_reason FROM admission WHERE id = ?", id);
    }

    private UUID currentBed(UUID t, UUID id) throws Exception {
        String v = str(t, "SELECT current_bed_id FROM admission WHERE id = ?", id);
        return v == null ? null : UUID.fromString(v);
    }

    private long openAssignmentCount(UUID t, UUID bedId) throws Exception {
        return count(t, "SELECT count(*) FROM bed_assignment WHERE bed_id = ? AND to_ts IS NULL", bedId);
    }

    private String admittedAuditState(UUID t, UUID entityId) throws Exception {
        return str(t, "SELECT coalesce(new_state::text,'') FROM audit_log WHERE entity_id = ? AND action = 'PATIENT_ADMITTED'", entityId);
    }

    private long auditCount(UUID t, UUID entityId, String action) throws Exception {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            setTenant(c, t);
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

    private long count(UUID t, String sql, UUID p) throws Exception {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            setTenant(c, t);
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                ps.setObject(1, p);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    long n = rs.getLong(1);
                    c.rollback();
                    return n;
                }
            }
        }
    }

    private String str(UUID t, String sql, UUID p) throws Exception {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            setTenant(c, t);
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                ps.setObject(1, p);
                try (ResultSet rs = ps.executeQuery()) {
                    String v = rs.next() ? rs.getString(1) : null;
                    c.rollback();
                    return v;
                }
            }
        }
    }

    private void setTenant(Connection c, UUID t) throws Exception {
        try (PreparedStatement ps = c.prepareStatement("SELECT set_config('app.current_tenant', ?, true)")) {
            ps.setString(1, t.toString());
            ps.execute();
        }
    }
}
