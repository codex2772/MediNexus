package com.clinova.crypto;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.springframework.stereotype.Component;

/**
 * Flyway Java migration (ADR-0020 §5): encrypts existing plaintext PII/PHI in place, right after V12 adds
 * the blind-index column. It is a Java migration (not SQL) because encryption needs the application key —
 * so it delegates to {@link PiiBackfill}, using Flyway's owner connection (which sees all tenants' rows).
 *
 * <p>Registered as a Spring bean so Spring Boot injects it into Flyway's {@code javaMigrations} with the
 * {@link PiiBackfill}/{@link FieldCipher} beans wired in. Idempotent (skips already-ciphertext values), so
 * on a fresh/empty database it is simply a no-op.
 */
@Component
public class V13__Encrypt_existing_pii extends BaseJavaMigration {

    private final PiiBackfill backfill;

    public V13__Encrypt_existing_pii(PiiBackfill backfill) {
        this.backfill = backfill;
    }

    @Override
    public void migrate(Context context) throws Exception {
        backfill.encryptExisting(context.getConnection());
    }
}
