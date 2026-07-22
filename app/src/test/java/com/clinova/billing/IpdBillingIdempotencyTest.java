package com.clinova.billing;

import static org.assertj.core.api.Assertions.assertThat;

import com.clinova.AbstractPostgresIT;
import com.clinova.iam.UserProvisioningService;
import com.clinova.ipd.AdmissionService;
import com.clinova.ipd.AdmissionService.AdmitCommand;
import com.clinova.ipd.WardBedService;
import com.clinova.ipd.WardBedService.CreateBedCommand;
import com.clinova.ipd.WardBedService.CreateWardCommand;
import com.clinova.ipd.WardType;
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
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * One inpatient invoice per discharge, even under redelivery/concurrency (ADR-0024 §6). Fires many
 * concurrent {@code createDraftFromAdmission} calls at the same discharged admission — the structural
 * {@code unique(admission_id)} index means exactly one invoice results (the DB rejects the second writer),
 * proven, not asserted. Same discipline as the reminder idempotency (ADR-0018).
 */
class IpdBillingIdempotencyTest extends AbstractPostgresIT {

    private static final UUID SYSTEM_ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000000");
    private static final int CALLERS = 10;

    @Autowired private TenantProvisioningService tenants;
    @Autowired private FacilityService facilities;
    @Autowired private PatientRegistrationService patients;
    @Autowired private UserProvisioningService users;
    @Autowired private WardBedService wardBed;
    @Autowired private AdmissionService admissions;
    @Autowired private InvoiceService invoices;
    @Autowired private DataSource dataSource;

    @Test
    void concurrent_invoice_generation_yields_exactly_one_invoice() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID facilityId = UUID.randomUUID();
        UUID doctorId = UUID.randomUUID();
        tenants.createOrganization(tenantId, null, "Idempotent Hospital");

        UUID admissionId;
        TenantContext.set(tenantId, SYSTEM_ACTOR);
        try {
            facilities.registerFacility(new RegisterFacilityCommand(facilityId, "Main", "27AAAAA0000A1Z5",
                    "Idem Pvt Ltd", "1 Rd", "27"));
            UUID patientId = patients.register(new RegisterPatientCommand("Pat", "+919800008001",
                    "male", LocalDate.of(1970, 1, 1), facilityId)).getId();
            users.createUser(doctorId, tenantId, facilityId, null, "dr@idem.test", "Dr", "Doctor", "pw", SYSTEM_ACTOR);
            UUID ward = wardBed.createWard(new CreateWardCommand(facilityId, null, "W", WardType.GENERAL));
            UUID bed = wardBed.createBed(new CreateBedCommand(ward, "B-1", facilityId));
            admissionId = admissions.admit(new AdmitCommand(patientId, doctorId, bed, facilityId, "obs"));
        } finally {
            TenantContext.clear();
        }

        // Mark discharged WITHOUT the discharge event (so the listener doesn't pre-create the invoice) —
        // this lets us race the generator directly. Segment closed so bed-day counting has a to_ts.
        raw(tenantId, "UPDATE bed_assignment SET to_ts = now() WHERE admission_id = '" + admissionId + "'");
        raw(tenantId, "UPDATE admission SET status = 'DISCHARGED' WHERE id = '" + admissionId + "'");

        ExecutorService pool = Executors.newFixedThreadPool(CALLERS);
        CountDownLatch ready = new CountDownLatch(CALLERS);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < CALLERS; i++) {
            futures.add(pool.submit(() -> {
                TenantContext.set(tenantId, SYSTEM_ACTOR);
                try {
                    ready.countDown();
                    go.await();
                    invoices.createDraftFromAdmission(admissionId);
                } catch (RuntimeException expected) {
                    // DataIntegrityViolationException — lost the unique(admission_id) race; idempotent.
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

        assertThat(count(tenantId, "SELECT count(*) FROM invoice WHERE admission_id = '" + admissionId + "'"))
                .as("exactly one inpatient invoice under concurrency").isEqualTo(1);

        // Sequential redelivery too: further calls create nothing new.
        TenantContext.set(tenantId, SYSTEM_ACTOR);
        try {
            invoices.createDraftFromAdmission(admissionId);
            invoices.createDraftFromAdmission(admissionId);
        } finally {
            TenantContext.clear();
        }
        assertThat(count(tenantId, "SELECT count(*) FROM invoice WHERE admission_id = '" + admissionId + "'"))
                .as("still one after redelivery").isEqualTo(1);
    }

    private void raw(UUID tenant, String sql) throws Exception {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            setTenant(c, tenant);
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                ps.executeUpdate();
            }
            c.commit();
        }
    }

    private long count(UUID tenant, String sql) throws Exception {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            setTenant(c, tenant);
            try (PreparedStatement ps = c.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
                rs.next();
                long n = rs.getLong(1);
                c.rollback();
                return n;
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
