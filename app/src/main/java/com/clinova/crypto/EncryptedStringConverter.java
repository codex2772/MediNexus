package com.clinova.crypto;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/**
 * JPA converter that transparently encrypts a {@code String} column at rest (ADR-0020 §1). Applied
 * explicitly via {@code @Convert(converter = EncryptedStringConverter.class)} on the in-scope PII/PHI
 * fields (§3) — deliberately NOT {@code autoApply}, so only chosen columns are encrypted. The entity holds
 * plaintext in memory; only the database column is ciphertext.
 */
@Converter
public class EncryptedStringConverter implements AttributeConverter<String, String> {

    @Override
    public String convertToDatabaseColumn(String attribute) {
        return FieldCipherHolder.encrypt(attribute);
    }

    @Override
    public String convertToEntityAttribute(String dbData) {
        return FieldCipherHolder.decrypt(dbData);
    }
}
