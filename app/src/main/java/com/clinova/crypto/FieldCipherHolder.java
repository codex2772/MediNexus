package com.clinova.crypto;

/**
 * Static bridge so JPA {@code AttributeConverter}s and entity lifecycle callbacks — which Hibernate
 * instantiates outside the Spring container — can reach the Spring-managed {@link FieldCipher}. The single
 * instance is set by {@code FieldCipher}'s constructor during context startup, before any JPA read/write
 * occurs (the backfill migration uses the injected bean directly, not this holder).
 */
public final class FieldCipherHolder {

    private static volatile FieldCipher instance;

    private FieldCipherHolder() {
    }

    static void set(FieldCipher cipher) {
        instance = cipher;
    }

    public static FieldCipher get() {
        FieldCipher current = instance;
        if (current == null) {
            throw new IllegalStateException("FieldCipher not initialized yet — encryption unavailable");
        }
        return current;
    }

    public static String encrypt(String plaintext) {
        return get().encrypt(plaintext);
    }

    public static String decrypt(String stored) {
        return get().decrypt(stored);
    }

    public static String blindIndex(String plaintext) {
        return get().blindIndex(plaintext);
    }
}
