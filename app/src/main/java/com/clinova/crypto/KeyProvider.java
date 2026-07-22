package com.clinova.crypto;

import javax.crypto.SecretKey;

/**
 * The seam between field encryption and where the key actually lives (ADR-0020 §2). Callers depend only on
 * this interface; the concrete provider is chosen by configuration — a {@link LocalDevKeyProvider} default
 * for dev/CI (clearly non-production) and a real KMS binding behind a profile/config flag, credentials
 * never committed. Same decoupling pattern as {@code MessageProvider} (ADR-0018).
 *
 * <p>Designed for <b>envelope encryption</b>: a KEK in the KMS wraps a data key (DEK); the app holds the
 * unwrapped DEK in memory only. Every ciphertext carries its {@code keyId}, so a new key version can become
 * {@link #currentKeyId() current} while old rows still decrypt under their old key — rotation without a
 * single-pass re-encrypt.
 */
public interface KeyProvider {

    /** The key version new ciphertext is written under. */
    String currentKeyId();

    /** The AES key for a given version — used to decrypt values stamped with that {@code keyId}. */
    SecretKey encryptionKey(String keyId);

    default SecretKey currentEncryptionKey() {
        return encryptionKey(currentKeyId());
    }

    /** Separate HMAC key material for deterministic blind indexes (ADR-0020 §4). Stable — never rotated. */
    byte[] blindIndexKey();

    /** False for the dev provider — a hook for a startup posture check. */
    boolean productionGrade();

    /**
     * Introduce a new current key version and return its keyId (ADR-0022 §4). New writes use it; values
     * under older keyIds keep decrypting. Only providers that support rotation override this — the dev
     * provider has a single deterministic key and cannot rotate.
     */
    default String rotate() {
        throw new UnsupportedOperationException("This key provider does not support rotation");
    }
}
