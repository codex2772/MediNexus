package com.clinova.crypto;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Default, <b>NON-PRODUCTION</b> key provider (ADR-0020 §2). Derives an AES-256 encryption key and a
 * separate HMAC blind-index key from a configured master secret via keyed HKDF-style derivation. The key
 * is <b>deterministic across restarts</b> (unlike the ephemeral JWT key of ADR-0012) — otherwise every
 * restart would make all encrypted data unrecoverable.
 *
 * <p>Real deployments must supply {@code clinova.crypto.master-key} from a secret manager, or wire a real
 * KMS-backed {@link KeyProvider}. When the built-in dev default is in use, this logs a loud warning.
 */
public class LocalDevKeyProvider implements KeyProvider {

    private static final Logger log = LoggerFactory.getLogger(LocalDevKeyProvider.class);
    static final String DEV_DEFAULT_MASTER = "clinova-local-dev-master-key-CHANGE-ME";
    private static final String KEY_ID = "localv1";

    private final SecretKey encryptionKey;
    private final byte[] blindIndexKey;

    public LocalDevKeyProvider(String configuredMasterKey) {
        boolean usingDefault = configuredMasterKey == null || configuredMasterKey.isBlank()
                || configuredMasterKey.equals(DEV_DEFAULT_MASTER);
        String master = usingDefault ? DEV_DEFAULT_MASTER : configuredMasterKey;
        byte[] masterBytes = master.getBytes(StandardCharsets.UTF_8);
        this.encryptionKey = new SecretKeySpec(derive(masterBytes, "clinova:field-enc:v1"), "AES");
        this.blindIndexKey = derive(masterBytes, "clinova:blind-index:v1");
        if (usingDefault) {
            log.warn("SECURITY: field encryption is using the built-in NON-PRODUCTION master key. "
                    + "Set clinova.crypto.master-key from a secret manager (or wire a real KMS) before "
                    + "production — see ADR-0020.");
        }
    }

    /** Keyed derivation of a 32-byte subkey from the master secret (HMAC-SHA256 over a domain-separation label). */
    private static byte[] derive(byte[] masterBytes, String label) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(masterBytes, "HmacSHA256"));
            return mac.doFinal(label.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Failed to derive field-encryption subkey", e);
        }
    }

    @Override
    public String currentKeyId() {
        return KEY_ID;
    }

    @Override
    public SecretKey encryptionKey(String keyId) {
        if (!KEY_ID.equals(keyId)) {
            throw new IllegalArgumentException("Unknown key id (local dev has a single key version): " + keyId);
        }
        return encryptionKey;
    }

    @Override
    public byte[] blindIndexKey() {
        return blindIndexKey.clone();
    }

    @Override
    public boolean productionGrade() {
        return false;
    }
}
