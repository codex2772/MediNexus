package com.clinova.crypto;

import java.util.Base64;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * Thin client for HashiCorp Vault's <b>transit</b> engine (ADR-0022) — envelope encryption without a Vault
 * SDK dependency, over the {@link RestClient} we already have. The KEK is the transit key and <b>never
 * leaves Vault</b>: we only ask Vault to (a) mint a data key wrapped under the KEK, and (b) unwrap a wrapped
 * data key. Field crypto happens locally with the unwrapped DEK — Vault is never on the per-field path.
 *
 * <p>A cloud KMS binding (AWS KMS {@code GenerateDataKey}/{@code Decrypt}) is the same two operations behind
 * the same shape — swapping this client is the deploy-time work described in ADR-0022.
 */
public class VaultTransitClient {

    private static final Logger log = LoggerFactory.getLogger(VaultTransitClient.class);

    /** A freshly minted data key: {@code plaintext} for immediate caching, {@code wrapped} to persist. */
    public record DataKey(byte[] plaintext, String wrapped) {
    }

    private final RestClient http;
    private final String mount;
    private final String keyName;

    public VaultTransitClient(String address, String token, String mount, String keyName) {
        this.http = RestClient.builder()
                .baseUrl(address)
                .defaultHeader("X-Vault-Token", token)
                .build();
        this.mount = mount;
        this.keyName = keyName;
    }

    /** Idempotently ensure the transit engine is mounted and the KEK exists. */
    public void ensureEngineAndKey() {
        try {
            http.post().uri("/v1/sys/mounts/{mount}", mount)
                    .body(Map.of("type", "transit")).retrieve().toBodilessEntity();
        } catch (RestClientResponseException e) {
            if (!e.getResponseBodyAsString().contains("already in use")) {
                throw e;
            }
        }
        // Creating an existing key is a no-op in Vault — safe to call every startup.
        http.post().uri("/v1/{mount}/keys/{key}", mount, keyName).retrieve().toBodilessEntity();
        log.info("Vault transit ready (mount={}, key={})", mount, keyName);
    }

    /** Generate a data key: Vault returns it wrapped under the KEK AND (this call only) in plaintext. */
    @SuppressWarnings("unchecked")
    public DataKey generateDataKey() {
        Map<String, Object> body = http.post().uri("/v1/{mount}/datakey/plaintext/{key}", mount, keyName)
                .retrieve().body(Map.class);
        Map<String, Object> data = (Map<String, Object>) requireData(body).get("data");
        return new DataKey(
                Base64.getDecoder().decode((String) data.get("plaintext")),
                (String) data.get("ciphertext"));
    }

    /** Unwrap a previously wrapped data key — the only way to recover a DEK after restart (KEK stays in Vault). */
    @SuppressWarnings("unchecked")
    public byte[] unwrap(String wrapped) {
        Map<String, Object> body = http.post().uri("/v1/{mount}/decrypt/{key}", mount, keyName)
                .body(Map.of("ciphertext", wrapped)).retrieve().body(Map.class);
        Map<String, Object> data = (Map<String, Object>) requireData(body).get("data");
        return Base64.getDecoder().decode((String) data.get("plaintext"));
    }

    private Map<String, Object> requireData(Map<String, Object> body) {
        if (body == null || body.get("data") == null) {
            throw new IllegalStateException("Vault transit response missing data: " + body);
        }
        return body;
    }
}
