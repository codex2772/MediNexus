package com.clinova.billing;

import static org.assertj.core.api.Assertions.assertThat;

import com.clinova.AbstractPostgresIT;
import com.clinova.encounter.EncounterService;
import com.clinova.encounter.EncounterService.CreateEncounterCommand;
import com.clinova.shared.TenantContext;
import com.clinova.tenant.FacilityService;
import com.clinova.tenant.FacilityService.RegisterFacilityCommand;
import com.clinova.tenant.TenantProvisioningService;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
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
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.annotation.Transactional;

/**
 * Proves gap-free, duplicate-free invoice numbering under concurrency (Step 5, ADR-0017) — the test that
 * validates the locked-counter decision. Genuinely concurrent issue attempts against the same
 * facility/financial-year, PLUS operations that deliberately acquire the number then roll back. The
 * numbers that actually stuck must form a contiguous 1..N with no gaps and no duplicates.
 */
class InvoiceNumberingConcurrencyTest extends AbstractPostgresIT {

    private static final UUID SYSTEM_ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000000");
    private static final String GSTIN = "27AAAAA0000A1Z5";
    private static final int ISSUES = 10;
    private static final int ROLLBACKS = 4;

    @Autowired
    private TenantProvisioningService tenants;
    @Autowired
    private FacilityService facilities;
    @Autowired
    private EncounterService encounters;
    @Autowired
    private InvoiceService invoices;
    @Autowired
    private FailingIssueOp failingOp;
    @Autowired
    private DataSource dataSource;

    /** A transactional unit of work that acquires the next number then fails, forcing a rollback. */
    static class FailingIssueOp {
        private final InvoiceNumberService numbers;

        FailingIssueOp(InvoiceNumberService numbers) {
            this.numbers = numbers;
        }

        @Transactional
        public void acquireNumberThenFail(UUID tenantId, String gstin, String financialYear) {
            numbers.nextNumber(tenantId, gstin, financialYear); // burns a number inside this tx...
            throw new IllegalStateException("simulated failure after acquiring the number");
        }
    }

    @TestConfiguration
    static class Beans {
        @Bean
        FailingIssueOp failingIssueOp(InvoiceNumberService numbers) {
            return new FailingIssueOp(numbers);
        }
    }

    @Test
    void concurrent_issue_produces_a_gap_free_number_sequence_despite_rollbacks() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID facilityId = UUID.randomUUID();
        tenants.createOrganization(tenantId, null, "Numbering Clinic");
        String financialYear = com.clinova.billing.FinancialYears.of(Instant.now());

        // provision facility + N DRAFT invoices (same facility)
        List<UUID> draftInvoiceIds = new ArrayList<>();
        TenantContext.set(tenantId, SYSTEM_ACTOR);
        try {
            facilities.registerFacility(new RegisterFacilityCommand(facilityId, "Fac", GSTIN, "Clinic", "addr", "27"));
            for (int i = 0; i < ISSUES; i++) {
                UUID encounterId = encounters.create(new CreateEncounterCommand(UUID.randomUUID(), UUID.randomUUID(),
                        facilityId, null, null, null, null, null, null, null, "notes", "J06.9", "rx"));
                invoices.createDraftFromEncounter(encounterId);
                draftInvoiceIds.add(invoiceIdByEncounter(tenantId, encounterId));
            }
        } finally {
            TenantContext.clear();
        }

        // fire concurrent issues + deliberate rollbacks, released together
        ExecutorService pool = Executors.newFixedThreadPool(ISSUES + ROLLBACKS);
        CountDownLatch ready = new CountDownLatch(ISSUES + ROLLBACKS);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < ISSUES; i++) {
            UUID invoiceId = draftInvoiceIds.get(i);
            futures.add(pool.submit(() -> {
                TenantContext.set(tenantId, SYSTEM_ACTOR);
                try {
                    ready.countDown();
                    go.await();
                    invoices.issue(invoiceId, facilityId);
                    return null;
                } finally {
                    TenantContext.clear();
                }
            }));
        }
        for (int i = 0; i < ROLLBACKS; i++) {
            futures.add(pool.submit(() -> {
                TenantContext.set(tenantId, SYSTEM_ACTOR);
                try {
                    ready.countDown();
                    go.await();
                    try {
                        failingOp.acquireNumberThenFail(tenantId, GSTIN, financialYear);
                    } catch (RuntimeException expected) {
                        // deliberate rollback — the number must be reused, not lost
                    }
                    return null;
                } finally {
                    TenantContext.clear();
                }
            }));
        }
        ready.await();
        go.countDown();
        for (Future<?> f : futures) {
            f.get();
        }
        pool.shutdown();

        // the numbers that actually stuck: exactly 1..N, gap-free, unique
        List<Long> seqs = issuedSequenceNumbers(tenantId, facilityId);
        assertThat(seqs).as("every issue got a number").hasSize(ISSUES);
        assertThat(seqs).as("no duplicates").doesNotHaveDuplicates();
        List<Long> expected = new ArrayList<>();
        for (long n = 1; n <= ISSUES; n++) {
            expected.add(n);
        }
        assertThat(seqs).as("contiguous 1..N with no gaps — rolled-back numbers were reused")
                .containsExactlyElementsOf(expected);
    }

    private UUID invoiceIdByEncounter(UUID tenant, UUID encounterId) throws Exception {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            setTenant(c, tenant);
            try (PreparedStatement ps = c.prepareStatement("SELECT id FROM invoice WHERE encounter_id = ?")) {
                ps.setObject(1, encounterId);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    UUID id = rs.getObject("id", UUID.class);
                    c.rollback();
                    return id;
                }
            }
        }
    }

    private List<Long> issuedSequenceNumbers(UUID tenant, UUID facilityId) throws Exception {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            setTenant(c, tenant);
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT invoice_seq FROM invoice WHERE facility_id = ? AND status = 'ISSUED' ORDER BY invoice_seq")) {
                ps.setObject(1, facilityId);
                try (ResultSet rs = ps.executeQuery()) {
                    List<Long> out = new ArrayList<>();
                    while (rs.next()) {
                        out.add(rs.getLong(1));
                    }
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
