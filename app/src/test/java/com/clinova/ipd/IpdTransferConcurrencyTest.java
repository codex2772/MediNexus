package com.clinova.ipd;

import static org.assertj.core.api.Assertions.assertThat;

import com.clinova.AbstractPostgresIT;
import com.clinova.ipd.AdmissionService.AdmitCommand;
import com.clinova.ipd.AdmissionService.TransferCommand;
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
 * The temporal-integrity core under real concurrency (ADR-0023 §4, Step 6). N admitted patients (each in
 * their own bed) all transfer to the SAME vacant target bed at once. Exactly one wins; the rest roll back
 * entirely (their patient stays put). The invariants that must hold afterward: no bed has two open
 * assignments (no double-occupancy), every admission has exactly one open assignment (no patient in two
 * beds, none in zero beds), and the winner's source bed is vacated.
 */
class IpdTransferConcurrencyTest extends AbstractPostgresIT {

    private static final UUID SYSTEM_ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000000");
    private static final int MOVERS = 10;

    @Autowired private TenantProvisioningService tenants;
    @Autowired private FacilityService facilities;
    @Autowired private PatientRegistrationService patients;
    @Autowired private UserProvisioningService users;
    @Autowired private WardBedService wardBed;
    @Autowired private AdmissionService admissions;
    @Autowired private DataSource dataSource;

    @Test
    void concurrent_transfers_to_one_bed_keep_temporal_integrity() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID facilityId = UUID.randomUUID();
        tenants.createOrganization(tenantId, null, "Transfer Hospital");

        UUID targetBed;
        UUID doctorId = UUID.randomUUID();
        List<UUID> admissionIds = new ArrayList<>();
        TenantContext.set(tenantId, SYSTEM_ACTOR);
        try {
            facilities.registerFacility(new RegisterFacilityCommand(facilityId, "Main", "27AAAAA0000A1Z5",
                    "Transfer Hospital Pvt Ltd", "1 Rd", "27"));
            users.createUser(doctorId, tenantId, facilityId, null, "dr@tx.test", "Dr", "Doctor", "pw", SYSTEM_ACTOR);
            UUID wardId = wardBed.createWard(new CreateWardCommand(facilityId, null, "W", WardType.GENERAL));
            targetBed = wardBed.createBed(new CreateBedCommand(wardId, "TARGET", facilityId));
            for (int i = 0; i < MOVERS; i++) {
                UUID sourceBed = wardBed.createBed(new CreateBedCommand(wardId, "S-" + i, facilityId));
                UUID patientId = patients.register(new RegisterPatientCommand("P" + i, "+91980001" + (1000 + i),
                        "male", LocalDate.of(1980, 1, 1), facilityId)).getId();
                admissionIds.add(admissions.admit(new AdmitCommand(patientId, doctorId, sourceBed, facilityId, "r")));
            }
        } finally {
            TenantContext.clear();
        }

        ExecutorService pool = Executors.newFixedThreadPool(MOVERS);
        CountDownLatch ready = new CountDownLatch(MOVERS);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger wins = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();
        for (UUID admissionId : admissionIds) {
            futures.add(pool.submit(() -> {
                TenantContext.set(tenantId, SYSTEM_ACTOR);
                try {
                    ready.countDown();
                    go.await();
                    admissions.transfer(new TransferCommand(admissionId, targetBed, facilityId));
                    wins.incrementAndGet();
                } catch (RuntimeException expected) {
                    conflicts.incrementAndGet();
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

        assertThat(wins.get()).as("exactly one transfer won the target bed").isEqualTo(1);
        assertThat(conflicts.get()).as("the rest rolled back cleanly").isEqualTo(MOVERS - 1);

        // No double-occupancy: no bed has more than one OPEN assignment.
        assertThat(count(tenantId, "SELECT count(*) FROM (SELECT bed_id FROM bed_assignment "
                + "WHERE to_ts IS NULL GROUP BY bed_id HAVING count(*) > 1) x"))
                .as("no bed double-occupied").isZero();
        // No patient in two beds / zero beds: exactly one open assignment per admission, total == MOVERS.
        assertThat(count(tenantId, "SELECT count(*) FROM bed_assignment WHERE to_ts IS NULL"))
                .as("every admission still occupies exactly one bed").isEqualTo(MOVERS);
        assertThat(count(tenantId, "SELECT count(*) FROM (SELECT admission_id FROM bed_assignment "
                + "WHERE to_ts IS NULL GROUP BY admission_id HAVING count(*) > 1) x"))
                .as("no admission occupies two beds").isZero();
        // Target occupied once; the winner's source vacated → N occupied beds among N+1, exactly 1 vacant.
        assertThat(count(tenantId, "SELECT count(*) FROM bed_assignment WHERE bed_id = '" + targetBed + "' AND to_ts IS NULL"))
                .as("target has exactly one open assignment").isEqualTo(1);
        assertThat(count(tenantId, "SELECT count(*) FROM bed WHERE state = 'VACANT'"))
                .as("exactly one bed (the winner's vacated source) is now vacant").isEqualTo(1);
        assertThat(count(tenantId, "SELECT count(*) FROM bed WHERE state = 'OCCUPIED'"))
                .as("target + the losers' sources are occupied").isEqualTo(MOVERS);
    }

    private long count(UUID t, String sql) throws Exception {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            try (PreparedStatement set = c.prepareStatement("SELECT set_config('app.current_tenant', ?, true)")) {
                set.setString(1, t.toString());
                set.execute();
            }
            try (PreparedStatement ps = c.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
                rs.next();
                long n = rs.getLong(1);
                c.rollback();
                return n;
            }
        }
    }
}
