package com.clinova.crypto;

import java.util.List;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Persists <b>wrapped</b> key material (ADR-0022) in {@code field_encryption_key}. Storing the wrapped form
 * is safe: it is opaque without the KEK, which lives only in the KMS. On startup the provider loads these
 * rows and unwraps each via the KMS — the only way to recover a DEK, so the app never holds the KEK.
 *
 * <p>Not tenant-scoped: encryption keys are global to the deployment (RLS handles tenant isolation
 * separately). {@code purpose} is {@code DEK} (field encryption, versioned/rotated) or {@code BLIND_INDEX}
 * (the stable HMAC key, never rotated with the DEK).
 */
public class JdbcWrappedKeyStore {

    public record StoredKey(String keyId, String purpose, String wrapped, boolean current) {
    }

    static final String PURPOSE_DEK = "DEK";
    static final String PURPOSE_BLIND_INDEX = "BLIND_INDEX";

    private final JdbcTemplate jdbc;

    public JdbcWrappedKeyStore(DataSource dataSource) {
        this.jdbc = new JdbcTemplate(dataSource);
    }

    public List<StoredKey> loadAll() {
        return jdbc.query("SELECT key_id, purpose, wrapped_key, is_current FROM field_encryption_key",
                (rs, i) -> new StoredKey(rs.getString("key_id"), rs.getString("purpose"),
                        rs.getString("wrapped_key"), rs.getBoolean("is_current")));
    }

    public void save(StoredKey key) {
        jdbc.update("INSERT INTO field_encryption_key (key_id, purpose, wrapped_key, is_current) VALUES (?, ?, ?, ?)",
                key.keyId(), key.purpose(), key.wrapped(), key.current());
    }

    /** Make {@code keyId} the sole current DEK (atomic: clear the rest, set this one). */
    public void setCurrentDek(String keyId) {
        jdbc.update("UPDATE field_encryption_key SET is_current = (key_id = ?) WHERE purpose = ?",
                keyId, PURPOSE_DEK);
    }
}
