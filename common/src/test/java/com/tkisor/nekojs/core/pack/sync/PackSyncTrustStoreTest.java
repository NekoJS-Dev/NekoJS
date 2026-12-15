package com.tkisor.nekojs.core.pack.sync;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Trust store tests: a trusted bucket is still there after the store is rebuilt (persistence),
 * addresses are normalized, signing keys are added and looked up by pinning, and a corrupt file
 * degrades to an empty store.
 */
class PackSyncTrustStoreTest {

    @TempDir
    Path dir;

    @Test
    void serverTrustPersistsAcrossReload() {
        Path file = dir.resolve("trusted-servers.json");
        PackSyncTrustStore store = new PackSyncTrustStore(file);
        String bucket = PackSyncTrustStore.bucketFor("play.example.com");

        assertFalse(store.isServerTrusted(bucket));
        store.trustServer("play.example.com");
        assertTrue(store.isServerTrusted(bucket));

        // A rebuilt instance (a game restart) reads the trust back from disk.
        PackSyncTrustStore reloaded = new PackSyncTrustStore(file);
        assertTrue(reloaded.isServerTrusted(bucket));
        assertTrue(Files.isRegularFile(file));
    }

    @Test
    void bucketIsCaseAndWhitespaceInsensitive() {
        assertEquals(
            PackSyncTrustStore.bucketFor("play.example.com"),
            PackSyncTrustStore.bucketFor("  PLAY.Example.COM "));
        assertFalse(PackSyncTrustStore.bucketFor("a.com").equals(PackSyncTrustStore.bucketFor("b.com")));
    }

    @Test
    void onlyTheDefaultEndpointInheritsHostOnlyTrustAndLegacyPins() throws Exception {
        Path file = dir.resolve("legacy.json");
        String oldBucket = PackHasher.toHex(PackHasher.sha256().digest(
                "play.example.com".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        Files.writeString(file, """
                {
                  "trustedServers": { "%s": { "serverAddress": "PLAY.example.com" } },
                  "trustedKeys": {
                    "author": { "serverAddress": "play.example.com", "publicKey": "LEGACY" },
                    "other": { "serverAddress": "play.example.com:25566", "publicKey": "OTHER" }
                  }
                }
                """.formatted(oldBucket));
        var store = new PackSyncTrustStore(file);
        var primary = store.forServer("play.example.com:25565");
        var other = store.forServer("play.example.com:25566");
        assertEquals(oldBucket, PackSyncTrustStore.bucketFor("play.example.com:25565"));
        assertTrue(store.isServerTrusted(oldBucket));
        assertFalse(store.isServerTrusted(PackSyncTrustStore.bucketFor("play.example.com:25566")));
        assertEquals("LEGACY", primary.trustedPublicKey("author"));
        assertNull(other.trustedPublicKey("author"));
        assertFalse(primary.pin("author", "ROTATED", "fingerprint"));
        assertTrue(store.untrustServer("play.example.com:25565"));
        assertNull(primary.trustedPublicKey("author"));
        assertEquals("OTHER", other.trustedPublicKey("other"));
    }

    @Test
    void normalizesIpv6AndRejectsInvalidEndpoints() {
        assertEquals(PackSyncTrustStore.bucketFor("2001:db8::1"),
                PackSyncTrustStore.bucketFor("[2001:DB8:0:0:0:0:0:1]:25565"));
        assertEquals(PackSyncTrustStore.normalizeAddress("[2001:db8::1]:25566"),
                PackSyncClient.normalizeRemoteAddress(java.net.InetSocketAddress.createUnresolved("2001:db8::1", 25566)));
        for (String bad : new String[] {"", ":25565", "localhost:", "localhost:65536", "[::1", "[::1]abc", "host:0"}) {
            assertThrows(IllegalArgumentException.class, () -> PackSyncTrustStore.normalizeAddress(bad));
        }
    }

    @Test
    void pinsAreScopedByEndpointAndRequireExplicitReset() {
        PackSyncTrustStore store = new PackSyncTrustStore(dir.resolve("keys.json"));
        var first = store.forServer("play.example.com");
        var second = store.forServer("play.example.com:25566");
        assertNull(first.trustedPublicKey("author-key"));
        assertTrue(store.trustServer("play.example.com"));
        assertTrue(store.trustServer("play.example.com:25566"));
        assertTrue(first.pin("author-key", "KEYDATA", "aa:bb"));
        assertNull(second.trustedPublicKey("author-key"));
        assertTrue(second.pin("author-key", "OTHER", "cc:dd"));
        assertTrue(store.trustServer("play.example.com:25565"));
        assertFalse(first.pin("author-key", "ROTATED", "ee:ff"));
        assertEquals("KEYDATA", first.trustedPublicKey("author-key"));
        assertTrue(store.untrustServer("PLAY.EXAMPLE.COM:25565"));
        assertNull(first.trustedPublicKey("author-key"));
        assertFalse(store.isServerTrusted(PackSyncTrustStore.bucketFor("play.example.com")));
        assertEquals("OTHER", second.trustedPublicKey("author-key"));
        assertTrue(store.isServerTrusted(PackSyncTrustStore.bucketFor("play.example.com:25566")));
        assertTrue(store.trustServer("play.example.com"));
        assertTrue(first.pin("author-key", "ROTATED", "ee:ff"));
    }

    @Test
    void corruptFileDegradesToEmptyStore() throws Exception {
        Path file = dir.resolve("corrupt.json");
        Files.writeString(file, "{ not json !!");
        PackSyncTrustStore store = new PackSyncTrustStore(file);

        assertFalse(store.isServerTrusted("whatever"));
        assertNull(store.forServer("play.example.com").trustedPublicKey("whatever"));

        // After the fallback the store still accepts new trust and overwrites the corrupt file.
        store.trustServer("play.example.com");
        assertTrue(new PackSyncTrustStore(file).isServerTrusted(PackSyncTrustStore.bucketFor("play.example.com")));
    }
}
