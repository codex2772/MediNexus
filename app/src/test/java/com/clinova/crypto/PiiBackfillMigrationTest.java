package com.clinova.crypto;

import static org.assertj.core.api.Assertions.assertThat;

import com.clinova.AbstractPostgresIT;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Proves the V13 backfill (ADR-0020 §5) encrypts <b>pre-existing plaintext</b> in place — not a
 * new-rows-only half migration. Seeds plaintext rows via the Flyway owner connection (bypasses RLS, sees
 * all tenants — exactly how the migration runs), invokes the real {@link PiiBackfill}, then reads the raw
 * columns back and asserts they are ciphertext and still decrypt to the original. Also asserts idempotency.
 */
class PiiBackfillMigrationTest extends AbstractPostgresIT {

    private static final String PLAIN_NAME = "Legacy Plaintext Patient";
    private static final String PLAIN_PHONE = "+919800022222";
    private static final String PLAIN_LEAD_NAME = "Legacy Lead";

    @Autowired
    private Flyway springFlyway;
    @Autowired
    private PiiBackfill backfill;
    @Autowired
    private FieldCipher cipher;

    private DataSource owner() {
        return springFlyway.getConfiguration().getDataSource();
    }

    @Test
    void backfill_encrypts_existing_plaintext_rows_in_place() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID patientId = UUID.randomUUID();
        UUID leadId = UUID.randomUUID();

        try (Connection c = owner().getConnection()) {
            c.setAutoCommit(true);
            // Simulate rows written before ADR-0020: plaintext directly in the (now-encrypted) columns.
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO patient "
                    + "(id, tenant_id, mrn, full_name, phone, created_via, status) VALUES (?,?,?,?,?,'online','active')")) {
                ps.setObject(1, patientId);
                ps.setObject(2, tenantId);
                ps.setString(3, "MRN-" + patientId.toString().substring(0, 8));
                ps.setString(4, PLAIN_NAME);
                ps.setString(5, PLAIN_PHONE);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO lead "
                    + "(id, tenant_id, source, contact_name, contact_phone, status) VALUES (?,?,'WEBSITE',?,?,'NEW')")) {
                ps.setObject(1, leadId);
                ps.setObject(2, tenantId);
                ps.setString(3, PLAIN_LEAD_NAME);
                ps.setString(4, PLAIN_PHONE);
                ps.executeUpdate();
            }

            // Run the real migration logic (V13 delegates to exactly this).
            backfill.encryptExisting(c);

            assertEncryptedPatient(c, patientId);
            assertThat(raw(c, "SELECT contact_name FROM lead WHERE id = ?", leadId))
                    .as("legacy lead name encrypted").startsWith("enc:").doesNotContain(PLAIN_LEAD_NAME);

            // Idempotent: a second pass leaves the already-encrypted values valid, not double-encrypted.
            backfill.encryptExisting(c);
            assertEncryptedPatient(c, patientId);

            // cleanup
            exec(c, "DELETE FROM patient WHERE id = '" + patientId + "'");
            exec(c, "DELETE FROM lead WHERE id = '" + leadId + "'");
        }
    }

    private void assertEncryptedPatient(Connection c, UUID patientId) throws Exception {
        String rawName = raw(c, "SELECT full_name FROM patient WHERE id = ?", patientId);
        String rawPhone = raw(c, "SELECT phone FROM patient WHERE id = ?", patientId);
        String rawBidx = raw(c, "SELECT phone_bidx FROM patient WHERE id = ?", patientId);
        assertThat(rawName).as("migrated name is ciphertext").startsWith("enc:").doesNotContain(PLAIN_NAME);
        assertThat(rawPhone).as("migrated phone is ciphertext").startsWith("enc:").doesNotContain(PLAIN_PHONE);
        assertThat(rawBidx).as("blind index populated from the plaintext").isEqualTo(cipher.blindIndex(PLAIN_PHONE));
        // still decrypts to the original
        assertThat(cipher.decrypt(rawName)).isEqualTo(PLAIN_NAME);
        assertThat(cipher.decrypt(rawPhone)).isEqualTo(PLAIN_PHONE);
    }

    private String raw(Connection c, String sql, UUID param) throws Exception {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setObject(1, param);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    private void exec(Connection c, String sql) throws Exception {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.execute();
        }
    }
}
