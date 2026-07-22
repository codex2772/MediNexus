package com.clinova.crypto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.clinova.AbstractPostgresIT;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Proves the KMS-backed provider against a REAL external key service — local HashiCorp Vault transit
 * (ADR-0022), run offline. Gated by {@code -Dclinova.kms.test=true} so the default suite never depends on
 * Vault (dev/CI runs on {@link LocalDevKeyProvider}). Run it:
 * <pre>
 *   docker compose up -d vault
 *   ./gradlew :app:test -PexternalDb=true -PdbUrl=... -PkmsTest=true \
 *       -PvaultAddr=http://localhost:8200 -PvaultToken=root --tests '*VaultKmsIntegrationTest'
 * </pre>
 *
 * <p>Same "prove it, don't assert it" rigor as {@code FieldEncryptionRawSqlTest}: the DEK is wrapped by the
 * KEK (which never leaves Vault), decrypt works, and rotation makes old + new keyId coexist — including
 * across a simulated restart that reloads the wrapped DEKs from the DB and unwraps them via Vault.
 */
@EnabledIfSystemProperty(named = "clinova.kms.test", matches = "true")
class VaultKmsIntegrationTest extends AbstractPostgresIT {

    private static final String VAULT_KEY = "clinova-fields-test";
    private static final String PHONE = "+919812345678";

    @Autowired
    private DataSource dataSource;
    @Autowired
    private Flyway springFlyway;

    private String vaultAddr() {
        return System.getProperty("clinova.vault.addr", "http://localhost:8200");
    }

    private String vaultToken() {
        return System.getProperty("clinova.vault.token", "root");
    }

    private VaultKeyProvider newProvider() {
        return new VaultKeyProvider(
                new VaultTransitClient(vaultAddr(), vaultToken(), "transit", VAULT_KEY),
                new JdbcWrappedKeyStore(dataSource));
    }

    @Test
    void envelope_encryption_and_rotation_work_against_real_vault() throws Exception {
        cleanKeyTable();

        VaultKeyProvider provider = newProvider();
        FieldCipher cipher = new FieldCipher(provider); // @PostConstruct not called → does not touch the shared holder

        // --- envelope: encrypt/decrypt under the KMS-issued DEK ---
        String v1 = cipher.encrypt("clinical-secret-one");
        assertThat(v1).as("stamped with the DEK version").startsWith("enc:kms-1:");
        assertThat(cipher.decrypt(v1)).isEqualTo("clinical-secret-one");

        // --- the app persisted only the WRAPPED DEK; the KEK never left Vault ---
        String wrapped = wrappedKeyOf("kms-1");
        assertThat(wrapped).as("stored DEK is Vault-wrapped, not raw key bytes").startsWith("vault:");

        // --- blind index is deterministic and (below) stable across rotation ---
        String biBefore = cipher.blindIndex(PHONE);
        assertThat(biBefore).isNotNull().isEqualTo(cipher.blindIndex(PHONE));

        // --- rotate: new current DEK; OLD ciphertext still decrypts (coexistence) ---
        String newId = provider.rotate();
        assertThat(newId).isEqualTo("kms-2");
        assertThat(provider.currentKeyId()).isEqualTo("kms-2");
        assertThat(cipher.blindIndex(PHONE)).as("blind index unchanged by DEK rotation").isEqualTo(biBefore);

        String v2 = cipher.encrypt("clinical-secret-two");
        assertThat(v2).as("new writes use the new DEK version").startsWith("enc:kms-2:");
        assertThat(cipher.decrypt(v2)).isEqualTo("clinical-secret-two");
        assertThat(cipher.decrypt(v1)).as("v1-era value still decrypts after rotation").isEqualTo("clinical-secret-one");

        // --- simulated restart: a fresh provider reloads wrapped DEKs from the DB, unwraps via Vault ---
        FieldCipher restarted = new FieldCipher(newProvider());
        assertThat(restarted.decrypt(v1)).as("v1 decrypts after restart").isEqualTo("clinical-secret-one");
        assertThat(restarted.decrypt(v2)).as("v2 decrypts after restart").isEqualTo("clinical-secret-two");

        // --- cross-domain values (e.g. dev keyId) are not silently mis-decrypted ---
        assertThatThrownBy(() -> restarted.decrypt("enc:localv1:AAAAAAAAAAAAAAAAAAAAAA=="))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** Cleanup uses the Flyway owner datasource — the app role has no DELETE on the key table (by design). */
    private void cleanKeyTable() throws Exception {
        DataSource owner = springFlyway.getConfiguration().getDataSource();
        try (Connection c = owner.getConnection(); Statement s = c.createStatement()) {
            s.execute("DELETE FROM field_encryption_key");
        }
    }

    private String wrappedKeyOf(String keyId) throws Exception {
        DataSource owner = springFlyway.getConfiguration().getDataSource();
        try (Connection c = owner.getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT wrapped_key FROM field_encryption_key WHERE key_id = ?")) {
            ps.setString(1, keyId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }
}
