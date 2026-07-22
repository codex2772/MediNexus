package com.clinova.crypto;

import com.clinova.crypto.JdbcWrappedKeyStore.StoredKey;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Production {@link KeyProvider} backed by a KMS via envelope encryption (ADR-0022). The KEK stays in the
 * KMS ({@link VaultTransitClient}); this provider holds only <b>data keys (DEKs)</b>, obtained wrapped and
 * cached unwrapped in memory (the deliberate ADR-0022 §1 tradeoff — DEK cache vs. per-field KMS calls).
 *
 * <p>Field crypto ({@link FieldCipher}) then runs locally with the cached DEK, never touching the KMS.
 * {@code keyId} identifies the DEK version, so rotation ({@link #rotate()}) adds a new current DEK while
 * older ciphertext keeps decrypting — every DEK's wrapped form is persisted and re-unwrapped on startup.
 */
public class VaultKeyProvider implements KeyProvider {

    private static final Logger log = LoggerFactory.getLogger(VaultKeyProvider.class);
    private static final String DEK_PREFIX = "kms-";
    private static final String BLIND_INDEX_ID = "blind-index-1";

    private final VaultTransitClient kms;
    private final JdbcWrappedKeyStore store;
    private final Map<String, SecretKey> deks = new ConcurrentHashMap<>();
    private volatile boolean initialized;
    private volatile String currentKeyId;
    private volatile byte[] blindIndexKey;

    public VaultKeyProvider(VaultTransitClient kms, JdbcWrappedKeyStore store) {
        this.kms = kms;
        this.store = store;
        // Deliberately NO DB/KMS access here: this bean is a transitive dependency of the Flyway migration
        // (via FieldCipher → PiiBackfill → V13), so touching field_encryption_key at construction would
        // deadlock ordering — the table is created by Flyway (V14). Initialize lazily on first use, by which
        // point migrations have run. (On a fresh KMS deployment, V13 has no plaintext to encrypt, so field
        // crypto — and thus this init — is never triggered during migration.)
    }

    private void ensureInitialized() {
        if (!initialized) {
            synchronized (this) {
                if (!initialized) {
                    initialize();
                    initialized = true;
                }
            }
        }
    }

    private void initialize() {
        kms.ensureEngineAndKey();
        for (StoredKey k : store.loadAll()) {
            if (JdbcWrappedKeyStore.PURPOSE_DEK.equals(k.purpose())) {
                deks.put(k.keyId(), new SecretKeySpec(kms.unwrap(k.wrapped()), "AES")); // unwrap needs the KEK → KMS
                if (k.current()) {
                    currentKeyId = k.keyId();
                }
            } else if (JdbcWrappedKeyStore.PURPOSE_BLIND_INDEX.equals(k.purpose()) && blindIndexKey == null) {
                blindIndexKey = kms.unwrap(k.wrapped());
            }
        }
        if (deks.isEmpty()) {
            newDataKey(true); // first run: mint the initial DEK
        } else if (currentKeyId == null) {
            currentKeyId = deks.keySet().iterator().next(); // defensive: no row flagged current
        }
        if (blindIndexKey == null) {
            VaultTransitClient.DataKey bi = kms.generateDataKey();
            store.save(new StoredKey(BLIND_INDEX_ID, JdbcWrappedKeyStore.PURPOSE_BLIND_INDEX, bi.wrapped(), false));
            blindIndexKey = bi.plaintext();
        }
        log.info("VaultKeyProvider ready — current DEK={}, {} version(s) cached", currentKeyId, deks.size());
    }

    /** Mint a new DEK from the KMS, persist its wrapped form, cache it, and (optionally) make it current. */
    private synchronized String newDataKey(boolean makeCurrent) {
        VaultTransitClient.DataKey dk = kms.generateDataKey();
        String keyId = nextDekId();
        store.save(new StoredKey(keyId, JdbcWrappedKeyStore.PURPOSE_DEK, dk.wrapped(), makeCurrent));
        deks.put(keyId, new SecretKeySpec(dk.plaintext(), "AES"));
        if (makeCurrent) {
            store.setCurrentDek(keyId);
            currentKeyId = keyId;
        }
        return keyId;
    }

    private String nextDekId() {
        int max = 0;
        for (String id : deks.keySet()) {
            if (id.startsWith(DEK_PREFIX)) {
                try {
                    max = Math.max(max, Integer.parseInt(id.substring(DEK_PREFIX.length())));
                } catch (NumberFormatException ignored) {
                    // non-numeric suffix — skip
                }
            }
        }
        return DEK_PREFIX + (max + 1);
    }

    @Override
    public String currentKeyId() {
        ensureInitialized();
        return currentKeyId;
    }

    @Override
    public SecretKey encryptionKey(String keyId) {
        ensureInitialized();
        SecretKey key = deks.get(keyId);
        if (key == null) {
            throw new IllegalArgumentException("Unknown DEK version: " + keyId
                    + " (a value from a different key domain, e.g. dev vs KMS — ADR-0022)");
        }
        return key;
    }

    @Override
    public byte[] blindIndexKey() {
        ensureInitialized();
        return blindIndexKey.clone();
    }

    @Override
    public boolean productionGrade() {
        return true;
    }

    @Override
    public synchronized String rotate() {
        ensureInitialized();
        String newId = newDataKey(true);
        log.info("Rotated field-encryption DEK — new current version {}", newId);
        return newId;
    }
}
