package com.clinova.ipd;

import static org.assertj.core.api.Assertions.assertThat;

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
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Double-occupancy under real concurrency (ADR-0023 §2, Step 6) — the IPD analogue of
 * {@code SlotBookingConcurrencyTest}. N staff admit N patients to the SAME vacant bed at the same instant;
 * exactly one wins (the versioned VACANT→OCCUPIED / active-assignment index), the rest get a clean 409, and
 * the bed ends OCCUPIED with exactly one open assignment.
 */
class IpdAdmissionConcurrencyTest extends AbstractPostgresIT {

    private static final UUID SYSTEM_ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000000");
    private static final int CONTENDERS = 12;

    @Autowired private TenantProvisioningService tenants;
    @Autowired private FacilityService facilities;
    @Autowired private PatientRegistrationService patients;
    @Autowired private UserProvisioningService users;
    @Autowired private WardBedService wardBed;
    @Autowired private AdmissionService admissions;
    @Autowired private DataSource dataSource;

    @Test
    void concurrent_admissions_to_one_bed_have_exactly_one_winner() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID facilityId = UUID.randomUUID();
        tenants.createOrganization(tenantId, null, "Race Hospital");

        UUID bedId;
        UUID doctorId = UUID.randomUUID();
        List<UUID> patientIds = new ArrayList<>();
        TenantContext.set(tenantId, SYSTEM_ACTOR);
        try {
            facilities.registerFacility(new RegisterFacilityCommand(facilityId, "Main", "27AAAAA0000A1Z5",
                    "Race Hospital Pvt Ltd", "1 Rd", "27"));
            users.createUser(doctorId, tenantId, facilityId, null, "dr@race.test", "Dr", "Doctor", "pw", SYSTEM_ACTOR);
            UUID wardId = wardBed.createWard(new CreateWardCommand(facilityId, null, "W", WardType.GENERAL));
            bedId = wardBed.createBed(new CreateBedCommand(wardId, "B-1", facilityId));
            for (int i = 0; i < CONTENDERS; i++) {
                patientIds.add(patients.register(new RegisterPatientCommand("P" + i, "+91980000" + (1000 + i),
                        "male", LocalDate.of(1980, 1, 1), facilityId)).getId());
            }
        } finally {
            TenantContext.clear();
        }

        ExecutorService pool = Executors.newFixedThreadPool(CONTENDERS);
        CountDownLatch ready = new CountDownLatch(CONTENDERS);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger wins = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < CONTENDERS; i++) {
            UUID patientId = patientIds.get(i);
            futures.add(pool.submit(() -> {
                TenantContext.set(tenantId, SYSTEM_ACTOR);
                try {
                    ready.countDown();
                    go.await();
                    admissions.admit(new AdmitCommand(patientId, doctorId, bedId, facilityId, "reason"));
                    wins.incrementAndGet();
                } catch (RuntimeException expected) {
                    conflicts.incrementAndGet(); // BedUnavailableException / lost race
                } finally {
                    TenantContext.clear();
                }
                return null;
            }));
        }
        ready.await();
        go.countDown();
        for (Future<?> f : futures) {
            f.get();
        }
        pool.shutdown();

        assertThat(wins.get()).as("exactly one admission succeeded").isEqualTo(1);
        assertThat(conflicts.get()).as("the rest got a clean conflict").isEqualTo(CONTENDERS - 1);
        assertThat(bedState(tenantId, bedId)).as("bed occupied exactly once").isEqualTo("OCCUPIED");
        assertThat(count(tenantId, "SELECT count(*) FROM bed_assignment WHERE bed_id = ? AND to_ts IS NULL", bedId))
                .as("exactly one open assignment for the bed").isEqualTo(1);
        assertThat(count(tenantId, "SELECT count(*) FROM admission WHERE current_bed_id = ?", bedId))
                .as("exactly one admission occupies the bed").isEqualTo(1);
    }

    private String bedState(UUID t, UUID id) throws Exception {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            setTenant(c, t);
            try (PreparedStatement ps = c.prepareStatement("SELECT state FROM bed WHERE id = ?")) {
                ps.setObject(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    String v = rs.getString(1);
                    c.rollback();
                    return v;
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

    private void setTenant(Connection c, UUID t) throws Exception {
        try (PreparedStatement ps = c.prepareStatement("SELECT set_config('app.current_tenant', ?, true)")) {
            ps.setString(1, t.toString());
            ps.execute();
        }
    }
}
