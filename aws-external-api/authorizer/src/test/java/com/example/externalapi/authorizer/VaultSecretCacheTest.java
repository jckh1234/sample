package com.example.externalapi.authorizer;

import com.fasterxml.jackson.core.JsonProcessingException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code VAULT_SECRET_FILE} is process-wide and the cache is static, so each test clears
 * {@code cachedVaultData} and puts the variable back. Surefire opens {@code java.base/java.util}
 * so the test can update the process environment.
 */
class VaultSecretCacheTest {
    private static final String VAULT_SECRET_FILE = "VAULT_SECRET_FILE";

    @TempDir
    Path tempDir;

    private String previousVaultSecretFile;

    @BeforeEach
    void isolateCache() throws Exception {
        previousVaultSecretFile = System.getenv(VAULT_SECRET_FILE);
        clearCache();
    }

    @AfterEach
    void releaseCache() throws Exception {
        try {
            setVaultSecretFile(previousVaultSecretFile);
        } finally {
            clearCache();
        }
    }

    @Test
    void loadsTheDataDataObject() throws Exception {
        Map<String, String> secrets = loadFresh("""
                {
                  "request_id": "req-1",
                  "lease_duration": 0,
                  "data": {
                    "data": {
                      "username": "ada",
                      "password": "s3cret",
                      "token": "okta-token"
                    },
                    "metadata": { "version": 2 }
                  }
                }
                """);

        assertEquals(List.of("username", "password", "token"), List.copyOf(secrets.keySet()));
        assertEquals("ada", secrets.get("username"));
        assertEquals("s3cret", secrets.get("password"));
        assertEquals("okta-token", secrets.get("token"));
        assertFalse(secrets.containsKey("request_id"));
        assertFalse(secrets.containsKey("version"));
    }

    @Test
    void secondGetAllReturnsTheCachedMap() throws Exception {
        Path file = tempDir.resolve("vault-secret.json");
        Files.writeString(file, secretFile("""
                {"username": "ada", "password": "s3cret"}
                """));
        setVaultSecretFile(file.toString());

        Map<String, String> first = VaultSecretCache.getAll();
        Files.writeString(file, secretFile("""
                {"username": "changed", "extra": "new"}
                """));
        Map<String, String> second = VaultSecretCache.getAll();

        assertSame(first, second);
        assertEquals("ada", second.get("username"));
        assertEquals("s3cret", second.get("password"));
        assertFalse(second.containsKey("extra"));
    }

    @Test
    void missingOrBlankVaultSecretFileIsRejected() throws Exception {
        assertSecretFileRejected(null);
        assertSecretFileRejected("");
        assertSecretFileRejected("   ");
        assertSecretFileRejected("\n\t");
    }

    @Test
    void missingSecretFileDoesNotPopulateTheCache() throws Exception {
        Path missing = tempDir.resolve("absent.json");
        setVaultSecretFile(missing.toString());
        assertThrows(NoSuchFileException.class, VaultSecretCache::getAll);

        Path present = tempDir.resolve("present.json");
        Files.writeString(present, secretFile("""
                {"username": "ada"}
                """));
        setVaultSecretFile(present.toString());
        assertEquals("ada", VaultSecretCache.getAll().get("username"));
    }

    @Test
    void nonObjectDataDataIsAnEmptyUnmodifiableMap() throws Exception {
        assertEmptyUnmodifiable(secretFile("[]"));
        assertEmptyUnmodifiable(secretFile("\"secret\""));
        assertEmptyUnmodifiable(secretFile("1"));
        assertEmptyUnmodifiable(secretFile("null"));
        assertEmptyUnmodifiable("""
                {"request_id": "req-1", "data": {"metadata": {"version": 1}}}
                """);
    }

    @Test
    void returnedMapIsUnmodifiable() throws Exception {
        Map<String, String> secrets = loadFresh(secretFile("""
                {"username": "ada"}
                """));
        assertThrows(UnsupportedOperationException.class, () -> secrets.put("extra", "nope"));
        assertEquals("ada", secrets.get("username"));
        assertFalse(secrets.containsKey("extra"));
    }

    @Test
    void malformedSecretFileDoesNotPopulateTheCache() throws Exception {
        Path file = tempDir.resolve("vault-secret.json");
        Files.writeString(file, "{");
        setVaultSecretFile(file.toString());
        assertThrows(JsonProcessingException.class, VaultSecretCache::getAll);

        Files.writeString(file, secretFile("""
                {"username": "ada"}
                """));
        assertEquals("ada", VaultSecretCache.getAll().get("username"));
    }

    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void secondThreadReusesTheMapLoadedByTheFirst() throws Exception {
        Path fifo = tempDir.resolve("secret.fifo");
        Process mkfifo = new ProcessBuilder("mkfifo", fifo.toString()).start();
        assertEquals(0, mkfifo.waitFor(), "mkfifo");
        setVaultSecretFile(fifo.toString());

        AtomicReference<Throwable> failure = new AtomicReference<>();
        AtomicReference<Map<String, String>> firstResult = new AtomicReference<>();
        AtomicReference<Map<String, String>> secondResult = new AtomicReference<>();
        Thread loader = new Thread(() -> readInto(firstResult, failure), "vault-loader");
        Thread waiter = new Thread(() -> readInto(secondResult, failure), "vault-waiter");
        loader.setDaemon(true);
        waiter.setDaemon(true);
        loader.start();
        waiter.start();

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        boolean sawBlocked = false;
        while (System.nanoTime() < deadline) {
            if (failure.get() != null) {
                throw new AssertionError("load failed before the second thread waited", failure.get());
            }
            if (loader.getState() == Thread.State.BLOCKED || waiter.getState() == Thread.State.BLOCKED) {
                sawBlocked = true;
                break;
            }
            Thread.sleep(5);
        }
        assertTrue(sawBlocked, "loader=" + loader.getState() + " waiter=" + waiter.getState());

        Thread writer = new Thread(() -> {
            try {
                Files.writeString(fifo, secretFile("""
                        {"token": "abc"}
                        """));
            } catch (Exception ex) {
                failure.compareAndSet(null, ex);
            }
        }, "vault-writer");
        writer.setDaemon(true);
        writer.start();
        try {
            loader.join(5_000);
            waiter.join(5_000);
            writer.join(5_000);
        } finally {
            unblock(fifo, loader, waiter, writer);
        }
        assertFalse(loader.isAlive(), "loader did not finish");
        assertFalse(waiter.isAlive(), "waiter did not finish");
        assertFalse(writer.isAlive(), "writer did not finish");
        if (failure.get() != null) {
            throw new AssertionError("concurrent load failed", failure.get());
        }

        assertEquals(Map.of("token", "abc"), firstResult.get());
        assertSame(firstResult.get(), secondResult.get());
    }

    private void assertEmptyUnmodifiable(String json) throws Exception {
        Map<String, String> secrets = loadFresh(json);
        assertTrue(secrets.isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> secrets.put("extra", "nope"));
    }

    private void assertSecretFileRejected(String value) throws Exception {
        setVaultSecretFile(value);
        IllegalStateException missing = assertThrows(IllegalStateException.class, VaultSecretCache::getAll);
        assertEquals("VAULT_SECRET_FILE environment variable is not set", missing.getMessage());
    }

    private Map<String, String> loadFresh(String json) throws Exception {
        clearCache();
        Path file = tempDir.resolve("vault-secret.json");
        Files.writeString(file, json);
        setVaultSecretFile(file.toString());
        return VaultSecretCache.getAll();
    }

    private static String secretFile(String dataDataJson) {
        return """
                {
                  "request_id": "req-1",
                  "data": {
                    "data": %s,
                    "metadata": { "version": 1 }
                  }
                }
                """.formatted(dataDataJson.trim());
    }

    private static void readInto(AtomicReference<Map<String, String>> result, AtomicReference<Throwable> failure) {
        try {
            result.set(VaultSecretCache.getAll());
        } catch (Throwable ex) {
            failure.compareAndSet(null, ex);
        }
    }

    private static void unblock(Path fifo, Thread loader, Thread waiter, Thread writer) {
        if (!loader.isAlive() && !waiter.isAlive()) {
            return;
        }
        Thread opener = new Thread(() -> {
            try {
                Files.writeString(fifo, "{}");
            } catch (Exception ignored) {
                // The original writer may already have closed the pipe.
            }
        }, "vault-unblock");
        opener.setDaemon(true);
        opener.start();
        try {
            loader.join(2_000);
            waiter.join(2_000);
            writer.join(2_000);
            opener.join(2_000);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private static void clearCache() throws Exception {
        Field field = VaultSecretCache.class.getDeclaredField("cachedVaultData");
        field.setAccessible(true);
        field.set(null, null);
    }

    @SuppressWarnings("unchecked")
    private static void setVaultSecretFile(String value) throws Exception {
        Map<String, String> env = System.getenv();
        Field field = env.getClass().getDeclaredField("m");
        try {
            field.setAccessible(true);
        } catch (RuntimeException ex) {
            throw new IllegalStateException(
                    "Cannot set VAULT_SECRET_FILE from a unit test without --add-opens java.base/java.util=ALL-UNNAMED",
                    ex);
        }
        Map<String, String> writable = (Map<String, String>) field.get(env);
        if (value == null) {
            writable.remove(VAULT_SECRET_FILE);
        } else {
            writable.put(VAULT_SECRET_FILE, value);
        }
    }
}
