package com.clinova.consent;

import static org.assertj.core.api.Assertions.assertThat;

import com.clinova.AbstractPostgresIT;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Proves the V11 data migration (ADR-0019 Step 5) preserves existing opt-outs — the actual migration
 * files, run against controlled data, not a hand-copied query. Because the shared test database is
 * already fully migrated (and V11 drops the {@code do_not_contact} column), this replays the real Flyway
 * scripts in an <b>isolated schema</b>: migrate to V10 (column exists), seed opted-out + contactable
 * rows, migrate to V11, then assert the opt-outs became WITHDRAWN/MARKETING/MIGRATED_LEGACY consent
 * records and the column is gone. Runs as the Flyway owner (superuser → bypasses RLS for seed/read).
 */
class OptOutConsentMigrationTest extends AbstractPostgresIT {

    private static final String SCHEMA = "consent_mig_test";

    @Autowired
    private Flyway springFlyway;

    private DataSource owner() {
        return springFlyway.getConfiguration().getDataSource();
    }

    @BeforeEach
    @AfterEach
    void dropSchema() throws Exception {
        try (Connection c = owner().getConnection(); Statement s = c.createStatement()) {
            s.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
        }
    }

    @Test
    void v11_migrates_do_not_contact_true_rows_to_withdrawn_marketing_consent() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID optedOutLead = UUID.randomUUID();
        UUID contactableLead = UUID.randomUUID();
        UUID optedOutPatient = UUID.randomUUID();
        UUID contactablePatient = UUID.randomUUID();

        // Phase 1 — real migrations up to V10 (do_not_contact column present).
        flywayTo("10");

        try (Connection c = owner().getConnection()) {
            c.setAutoCommit(true);
            insertLead(c, optedOutLead, tenantId, true);
            insertLead(c, contactableLead, tenantId, false);
            insertPatient(c, optedOutPatient, tenantId, true);
            insertPatient(c, contactablePatient, tenantId, false);
        }

        // Phase 2 — the migration under test.
        flywayTo("11");

        // The opted-out subjects each gained exactly one WITHDRAWN/MARKETING/MIGRATED_LEGACY record.
        assertMigratedWithdrawal(optedOutLead, "LEAD");
        assertMigratedWithdrawal(optedOutPatient, "PATIENT");
        // The contactable subjects gained nothing — behaviour unchanged for them.
        assertThat(consentCount(contactableLead)).as("contactable lead → no migrated record").isZero();
        assertThat(consentCount(contactablePatient)).as("contactable patient → no migrated record").isZero();

        // The placeholder column is gone from both tables — single source of truth (Step 5).
        assertThat(columnExists("lead", "do_not_contact")).as("lead.do_not_contact dropped").isFalse();
        assertThat(columnExists("patient", "do_not_contact")).as("patient.do_not_contact dropped").isFalse();
    }

    private void flywayTo(String version) {
        Flyway.configure()
                .dataSource(owner())
                .schemas(SCHEMA)
                .defaultSchema(SCHEMA)
                .createSchemas(true)
                .locations("classpath:db/migration")
                .target(MigrationVersion.fromVersion(version))
                .load()
                .migrate();
    }

    private void insertLead(Connection c, UUID id, UUID tenantId, boolean doNotContact) throws Exception {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + SCHEMA + ".lead "
                + "(id, tenant_id, source, contact_name, status, do_not_contact) "
                + "VALUES (?, ?, 'WEBSITE', 'X', 'NEW', ?)")) {
            ps.setObject(1, id);
            ps.setObject(2, tenantId);
            ps.setBoolean(3, doNotContact);
            ps.executeUpdate();
        }
    }

    private void insertPatient(Connection c, UUID id, UUID tenantId, boolean doNotContact) throws Exception {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + SCHEMA + ".patient "
                + "(id, tenant_id, mrn, full_name, created_via, status, do_not_contact) "
                + "VALUES (?, ?, ?, 'X', 'online', 'active', ?)")) {
            ps.setObject(1, id);
            ps.setObject(2, tenantId);
            ps.setString(3, "MRN-" + id.toString().substring(0, 8));
            ps.setBoolean(4, doNotContact);
            ps.executeUpdate();
        }
    }

    private void assertMigratedWithdrawal(UUID subjectId, String subjectType) throws Exception {
        try (Connection c = owner().getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT purpose, status, captured_via, captured_by_user_id, "
                     + "notice_version FROM " + SCHEMA + ".consent_record WHERE subject_id = ? AND subject_type = ?")) {
            ps.setObject(1, subjectId);
            ps.setString(2, subjectType);
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).as(subjectType + " opt-out produced a consent record").isTrue();
                assertThat(rs.getString("purpose")).isEqualTo("MARKETING_COMMUNICATION");
                assertThat(rs.getString("status")).isEqualTo("WITHDRAWN");
                assertThat(rs.getString("captured_via")).isEqualTo("MIGRATED_LEGACY");
                assertThat(rs.getObject("captured_by_user_id")).as("migrated → no staff actor").isNull();
                assertThat(rs.getString("notice_version")).isEqualTo("migrated-legacy");
                assertThat(rs.next()).as("exactly one migrated record").isFalse();
            }
        }
    }

    private long consentCount(UUID subjectId) throws Exception {
        try (Connection c = owner().getConnection();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT count(*) FROM " + SCHEMA + ".consent_record WHERE subject_id = ?")) {
            ps.setObject(1, subjectId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    private boolean columnExists(String table, String column) throws Exception {
        try (Connection c = owner().getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT count(*) FROM information_schema.columns "
                     + "WHERE table_schema = ? AND table_name = ? AND column_name = ?")) {
            ps.setString(1, SCHEMA);
            ps.setString(2, table);
            ps.setString(3, column);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1) > 0;
            }
        }
    }
}
