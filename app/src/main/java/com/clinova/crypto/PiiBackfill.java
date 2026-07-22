package com.clinova.crypto;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Encrypts <b>existing plaintext</b> PII/PHI in place (ADR-0020 §5 migration) — not a new-rows-only half
 * migration. Operates over a raw JDBC {@link Connection} (given by the Flyway migration, which connects as
 * the owner and therefore sees every tenant's rows in one pass). <b>Idempotent</b>: a value that is already
 * ciphertext ({@code enc:...}) is skipped, so re-running is safe.
 *
 * <p>Uses raw SQL deliberately: reading through JPA would run the {@link EncryptedStringConverter} and try
 * to <i>decrypt</i> the still-plaintext value. Reading raw lets us detect plaintext and rewrite it.
 */
@Component
public class PiiBackfill {

    private static final Logger log = LoggerFactory.getLogger(PiiBackfill.class);

    private final FieldCipher cipher;

    public PiiBackfill(FieldCipher cipher) {
        this.cipher = cipher;
    }

    /** Encrypt every in-scope column across all rows visible on {@code conn}; returns rows updated. */
    public int encryptExisting(Connection conn) throws SQLException {
        int updated = 0;
        updated += encryptColumns(conn, "patient", List.of("full_name", "phone"));
        updated += populatePatientPhoneBlindIndex(conn);
        updated += encryptColumns(conn, "lead", List.of("contact_name", "contact_phone", "contact_email"));
        updated += encryptColumns(conn, "encounter", List.of("clinical_notes", "diagnosis_code", "prescription"));
        updated += encryptColumns(conn, "invoice", List.of("recipient_name"));
        if (updated > 0) {
            log.info("PII backfill (ADR-0020): encrypted {} plaintext field value(s) in place", updated);
        }
        return updated;
    }

    private int encryptColumns(Connection conn, String table, List<String> columns) throws SQLException {
        record Update(String column, String ciphertext, Object id) {
        }
        List<Update> pending = new ArrayList<>();
        String sql = "SELECT id, " + String.join(", ", columns) + " FROM " + table;
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                Object id = rs.getObject("id");
                for (String column : columns) {
                    String value = rs.getString(column);
                    if (value != null && !cipher.isCiphertext(value)) {
                        pending.add(new Update(column, cipher.encrypt(value), id));
                    }
                }
            }
        }
        int updated = 0;
        for (Update u : pending) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE " + table + " SET " + u.column() + " = ? WHERE id = ?")) {
                ps.setString(1, u.ciphertext());
                ps.setObject(2, u.id());
                updated += ps.executeUpdate();
            }
        }
        return updated;
    }

    /** Compute/refresh the deterministic phone blind index from the (possibly already-encrypted) phone. */
    private int populatePatientPhoneBlindIndex(Connection conn) throws SQLException {
        record Update(String bidx, Object id) {
        }
        List<Update> pending = new ArrayList<>();
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT id, phone, phone_bidx FROM patient")) {
            while (rs.next()) {
                String rawPhone = rs.getString("phone");
                if (rawPhone == null) {
                    continue;
                }
                String plaintext = cipher.isCiphertext(rawPhone) ? cipher.decrypt(rawPhone) : rawPhone;
                String bidx = cipher.blindIndex(plaintext);
                if (bidx != null && !bidx.equals(rs.getString("phone_bidx"))) {
                    pending.add(new Update(bidx, rs.getObject("id")));
                }
            }
        }
        int updated = 0;
        for (Update u : pending) {
            try (PreparedStatement ps = conn.prepareStatement("UPDATE patient SET phone_bidx = ? WHERE id = ?")) {
                ps.setString(1, u.bidx());
                ps.setObject(2, u.id());
                updated += ps.executeUpdate();
            }
        }
        return updated;
    }
}
