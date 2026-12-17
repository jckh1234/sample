package com.example.externalapi.authorizer;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One-shot cache of a Vault KV v2 secret file for this execution environment.
 * {@code VAULT_SECRET_FILE} is the path of the JSON file. Callers receive the
 * {@code data.data} object.
 */
public final class VaultSecretCache {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    // volatile: guarantees any thread handling a later invocation sees the
    // map written during load, without needing to re-read the file.
    private static volatile Map<String, String> cachedVaultData;

    private VaultSecretCache() {
    }

    /**
     * Returns the cached secrets map, loading it from VAULT_SECRET_FILE on
     * the first call for this execution environment.
     */
    public static Map<String, String> getAll() throws IOException {
        if (cachedVaultData == null) {
            load();
        }
        return cachedVaultData;
    }

    private static synchronized void load() throws IOException {
        if (cachedVaultData != null) {
            // another thread already loaded it
            return;
        }

        String vaultSecretFile = System.getenv("VAULT_SECRET_FILE");
        if (vaultSecretFile == null || vaultSecretFile.isBlank()) {
            throw new IllegalStateException("VAULT_SECRET_FILE environment variable is not set");
        }
        String content = Files.readString(Path.of(vaultSecretFile));
        JsonNode root = MAPPER.readTree(content);
        JsonNode dataNode = root.path("data").path("data");
        Map<String, String> parsed = dataNode.isObject()
                ? MAPPER.convertValue(dataNode, new TypeReference<LinkedHashMap<String, String>>() { })
                : new LinkedHashMap<>();
        cachedVaultData = Collections.unmodifiableMap(parsed);
    }
}
