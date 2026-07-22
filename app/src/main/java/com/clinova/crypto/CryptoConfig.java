package com.clinova.crypto;

import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Selects the {@link KeyProvider} by config (ADR-0020 §2, ADR-0022): {@code clinova.crypto.provider=vault}
 * wires the production {@link VaultKeyProvider} (KMS envelope encryption); anything else falls back to the
 * dev {@link LocalDevKeyProvider}. The Vault bean is declared first so its {@code @ConditionalOnProperty}
 * wins and the {@code @ConditionalOnMissingBean} dev default backs off. Dev/CI never needs the KMS.
 */
@Configuration
public class CryptoConfig {

    /** Production KMS-backed provider (ADR-0022). Vault address/token come from env — never committed. */
    @Bean
    @ConditionalOnProperty(name = "clinova.crypto.provider", havingValue = "vault")
    KeyProvider vaultKeyProvider(
            @Value("${clinova.crypto.kms.vault.address}") String address,
            @Value("${clinova.crypto.kms.vault.token:}") String token,
            @Value("${clinova.crypto.kms.vault.mount:transit}") String mount,
            @Value("${clinova.crypto.kms.vault.key:clinova-fields}") String keyName,
            DataSource dataSource) {
        VaultTransitClient kms = new VaultTransitClient(address, token, mount, keyName);
        return new VaultKeyProvider(kms, new JdbcWrappedKeyStore(dataSource));
    }

    /** Dev/CI default (ADR-0020). Non-production; supersede it by setting {@code clinova.crypto.provider=vault}. */
    @Bean
    @ConditionalOnMissingBean(KeyProvider.class)
    KeyProvider localDevKeyProvider(@Value("${clinova.crypto.master-key:}") String masterKey) {
        return new LocalDevKeyProvider(masterKey);
    }
}
