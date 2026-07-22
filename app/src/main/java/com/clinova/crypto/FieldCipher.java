package com.clinova.crypto;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import jakarta.annotation.PostConstruct;
import org.springframework.stereotype.Component;

/**
 * AES-256-GCM field encryption + HMAC blind index (ADR-0020 §1/§4). GCM with a fresh random 12-byte IV per
 * value → <b>non-deterministic</b> ciphertext (the same plaintext encrypts differently each time), so
 * ciphertext never leaks which rows share a value. Stored format: {@code enc:<keyId>:<base64(iv‖ct‖tag)>};
 * the {@code keyId} prefix carries the key version so multiple versions coexist (rotation, §2).
 *
 * <p>The blind index is a <b>deterministic</b> HMAC-SHA256 under a separate key — used only where exact-
 * match lookup is required (phone dedupe, ADR-0015); it leaks equality on that one field by design.
 */
@Component
public class FieldCipher {

    private static final String PREFIX = "enc:";
    private static final String TRANSFORM = "AES/GCM/NoPadding";
    private static final int IV_LENGTH = 12;
    private static final int TAG_BITS = 128;

    private final KeyProvider keys;
    private final SecureRandom random = new SecureRandom();

    public FieldCipher(KeyProvider keys) {
        this.keys = keys;
    }

    /**
     * Register the Spring-managed cipher for JPA converters (instantiated by Hibernate, not Spring). Done in
     * {@code @PostConstruct} rather than the constructor so a test can build a {@code FieldCipher} over an
     * alternate provider (e.g. Vault, ADR-0022) without clobbering the context's registered cipher.
     */
    @PostConstruct
    void register() {
        FieldCipherHolder.set(this);
    }

    public boolean isCiphertext(String value) {
        return value != null && value.startsWith(PREFIX);
    }

    public String encrypt(String plaintext) {
        if (plaintext == null) {
            return null;
        }
        try {
            byte[] iv = new byte[IV_LENGTH];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(TRANSFORM);
            cipher.init(Cipher.ENCRYPT_MODE, keys.currentEncryptionKey(), new GCMParameterSpec(TAG_BITS, iv));
            byte[] ct = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] blob = new byte[iv.length + ct.length];
            System.arraycopy(iv, 0, blob, 0, iv.length);
            System.arraycopy(ct, 0, blob, iv.length, ct.length);
            return PREFIX + keys.currentKeyId() + ":" + Base64.getEncoder().encodeToString(blob);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Field encryption failed", e);
        }
    }

    public String decrypt(String stored) {
        if (stored == null) {
            return null;
        }
        if (!stored.startsWith(PREFIX)) {
            return stored; // lenient: legacy plaintext / not-yet-backfilled value — never crash a read
        }
        try {
            String rest = stored.substring(PREFIX.length());
            int sep = rest.indexOf(':');
            String keyId = rest.substring(0, sep);
            byte[] blob = Base64.getDecoder().decode(rest.substring(sep + 1));
            byte[] iv = Arrays.copyOfRange(blob, 0, IV_LENGTH);
            byte[] ct = Arrays.copyOfRange(blob, IV_LENGTH, blob.length);
            Cipher cipher = Cipher.getInstance(TRANSFORM);
            cipher.init(Cipher.DECRYPT_MODE, keys.encryptionKey(keyId), new GCMParameterSpec(TAG_BITS, iv));
            return new String(cipher.doFinal(ct), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Field decryption failed", e);
        }
    }

    /** Deterministic HMAC-SHA256 blind index for exact-match search (ADR-0020 §4). Null/blank → null. */
    public String blindIndex(String plaintext) {
        if (plaintext == null || plaintext.isBlank()) {
            return null;
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(keys.blindIndexKey(), "HmacSHA256"));
            return Base64.getEncoder().encodeToString(mac.doFinal(plaintext.trim().getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Blind index computation failed", e);
        }
    }
}
