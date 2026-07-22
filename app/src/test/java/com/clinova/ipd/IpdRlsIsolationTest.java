package com.clinova.ipd;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.clinova.AbstractPostgresIT;
import com.clinova.ipd.AdmissionService.AdmitCommand;
import com.clinova.ipd.WardBedService.CreateBedCommand;
import com.clinova.ipd.WardBedService.CreateWardCommand;
import com.clinova.iam.UserProvisioningService;
import com.clinova.patient.PatientRegistrationService;
import com.clinova.patient.PatientRegistrationService.RegisterPatientCommand;
import com.clinova.shared.TenantContext;
import com.clinova.tenant.FacilityService;
import com.clinova.tenant.FacilityService.RegisterFacilityCommand;
import com.clinova.tenant.TenantProvisioningService;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * New tables, new proof (ADR-0023 Step 7) — the same raw-SQL, no-tenant-predicate isolation test every
 * module ships, run against {@code ward}/{@code bed}/{@code admission}/{@code bed_assignment}. Queries go
 * through the least-privilege {@code clinova_app} datasource, so only RLS can be doing the filtering.
 */
class IpdRlsIsolationTest extends AbstractPostgresIT {

    private static final UUID SYSTEM_ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000000");

    @Autowired private TenantProvisioningService tenants;
    @Autowired private FacilityService facilities;
    @Autowired private PatientRegistrationService patients;
    @Autowired private UserProvisioningService users;
    @Autowired private WardBedService wardBed;
    @Autowired private AdmissionService admissions;
    @Autowired private DataSource dataSource;

    @Test
    void ipd_tables_isolate_tenants_at_the_database() throws Exception {
        UUID tenantA = UUID.randomUUID();
        UUID tenantB = UUID.randomUUID();
        tenants.createOrganization(tenantA, null, "IPD Tenant A");
        tenants.createOrganization(tenantB, null, "IPD Tenant B");

        UUID facilityId = UUID.randomUUID();
        UUID doctorId = UUID.randomUUID();
        UUID wardId;
        UUID bedId;
        UUID admissionId;
        TenantContext.set(tenantA, SYSTEM_ACTOR);
        try {
            facilities.registerFacility(new RegisterFacilityCommand(facilityId, "Main", "27AAAAA0000A1Z5",
                    "A Pvt Ltd", "1 Rd", "27"));
            UUID patientId = patients.register(new RegisterPatientCommand("Pat", "+919800009001",
                    "male", LocalDate.of(1980, 1, 1), facilityId)).getId();
            users.createUser(doctorId, tenantA, facilityId, null, "dr@a.test", "Dr", "Doctor", "pw", SYSTEM_ACTOR);
            wardId = wardBed.createWard(new CreateWardCommand(facilityId, null, "W", WardType.ICU));
            bedId = wardBed.createBed(new CreateBedCommand(wardId, "B-1", facilityId));
            admissionId = admissions.admit(new AdmitCommand(patientId, doctorId, bedId, facilityId, "reason"));
        } finally {
            TenantContext.clear();
        }

        // Tenant B cannot read any of A's IPD rows...
        assertThat(count(tenantB, "SELECT count(*) FROM ward WHERE id = ?", wardId)).isZero();
        assertThat(count(tenantB, "SELECT count(*) FROM bed WHERE id = ?", bedId)).isZero();
        assertThat(count(tenantB, "SELECT count(*) FROM admission WHERE id = ?", admissionId)).isZero();
        assertThat(count(tenantB, "SELECT count(*) FROM bed_assignment WHERE admission_id = ?", admissionId)).isZero();
        // ...but A sees its own.
        assertThat(count(tenantA, "SELECT count(*) FROM bed WHERE id = ?", bedId)).isEqualTo(1);
        assertThat(count(tenantA, "SELECT count(*) FROM bed_assignment WHERE admission_id = ?", admissionId)).isEqualTo(1);

        // Write isolation on bed: B can't UPDATE A's bed, and can't INSERT a bed owned by A.
        assertThat(update(tenantB, "UPDATE bed SET state = 'OCCUPIED' WHERE id = ?", bedId)).isZero();
        assertThatThrownBy(() -> insertBedOwnedBy(tenantB, tenantA))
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

    private long count(UUID scope, String sql, UUID param) throws SQLException {
        return asTenant(scope, c -> {
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                ps.setObject(1, param);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getLong(1);
                }
            }
        });
    }

    private int update(UUID scope, String sql, UUID param) throws SQLException {
        return asTenant(scope, c -> {
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                ps.setObject(1, param);
                return ps.executeUpdate();
            }
        });
    }

    private void insertBedOwnedBy(UUID scope, UUID rowTenant) throws SQLException {
        asTenant(scope, c -> {
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO bed "
                    + "(id, tenant_id, ward_id, facility_id, identifier, state) VALUES (?, ?, ?, ?, 'X', 'VACANT')")) {
                ps.setObject(1, UUID.randomUUID());
                ps.setObject(2, rowTenant);
                ps.setObject(3, UUID.randomUUID());
                ps.setObject(4, UUID.randomUUID());
                return ps.executeUpdate();
            }
        });
    }
}
