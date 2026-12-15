package com.tkisor.nekojs.core.pack.sync;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.core.fs.NekoJSPaths;

import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.Locale;

/// Records trusted servers and signing keys for client pack sync. For a trusted
/// server, the client pins the first verified key for each key ID. [PackSignatureVerifier]
/// rejects a different key presented under the same ID.
///
/// Lookups treat an unreadable or unparseable store as empty. Trust updates log
/// write failures; callers that require persistence must verify the stored value.
public final class PackSyncTrustStore {

    public static final String FILE_NAME = "trusted-servers.json";
    private static final int DEFAULT_PORT = 25565;

    private static volatile PackSyncTrustStore instance;

    private final Path file;

    public PackSyncTrustStore(Path file) {
        this.file = file;
    }

    public static PackSyncTrustStore get() {
        PackSyncTrustStore store = instance;
        if (store == null) {
            synchronized (PackSyncTrustStore.class) {
                store = instance;
                if (store == null) {
                    instance = store = new PackSyncTrustStore(
                        NekoJSPaths.get().config().resolve(FILE_NAME));
                }
            }
        }
        return store;
    }

    /** For tests: resets the default instance. The next get() rebuilds it from the current
     * NekoJSPaths. */
    static synchronized void resetForTest() {
        instance = null;
    }

    /// Returns a canonical socket identity without resolving host names. A bare IPv6 literal uses
    /// the default port. A literal with an explicit port must use brackets.
    public static String normalizeAddress(String serverAddress) {
        String input = serverAddress == null ? "" : serverAddress.trim();
        String host = input;
        int port = DEFAULT_PORT;
        int separator = input.indexOf(':');
        if (input.startsWith("[")) {
            int end = input.indexOf(']');
            if (end < 0 || !input.substring(1, end).contains(":")
                    || end + 1 < input.length() && input.charAt(end + 1) != ':') {
                throw new IllegalArgumentException("Invalid bracketed IPv6 address");
            }
            host = input.substring(1, end);
            if (end + 1 < input.length()) port = parsePort(input.substring(end + 2));
        } else if (separator >= 0 && separator == input.lastIndexOf(':')) {
            host = input.substring(0, separator);
            port = parsePort(input.substring(separator + 1));
        }
        return endpoint(host, port);
    }

    private static int parsePort(String value) {
        if (!value.matches("[0-9]{1,5}")) throw new IllegalArgumentException("Invalid server port");
        return Integer.parseInt(value);
    }

    static String endpoint(String host, int port) {
        if (host.isBlank() || host.chars().anyMatch(Character::isWhitespace)
                || host.matches(".*[\\[\\]/@?#].*") || port < 1 || port > 65535) {
            throw new IllegalArgumentException("Invalid server address or port");
        }
        if (host.contains(":")) {
            try {
                // Only numeric IPv6 literals enter this branch. Never resolve DNS aliases.
                host = InetAddress.getByName(host).getHostAddress();
                if (host.contains(":")) host = "[" + host + "]";
            } catch (UnknownHostException invalid) {
                throw new IllegalArgumentException("Invalid IPv6 address", invalid);
            }
        } else {
            host = host.toLowerCase(Locale.ROOT);
        }
        return host + ":" + port;
    }

    /// Preserve the old host-only cache and trust bucket for the default port alone.
    public static String bucketFor(String serverAddress) {
        String normalized = normalizeAddress(serverAddress);
        if (normalized.endsWith(":" + DEFAULT_PORT)) {
            normalized = normalized.substring(0, normalized.lastIndexOf(':'));
        }
        return hash(normalized);
    }

    private static String hash(String normalized) {
        return PackHasher.toHex(PackHasher.sha256().digest(normalized.getBytes(StandardCharsets.UTF_8)));
    }

    public synchronized boolean isServerTrusted(String bucket) {
        return object(readRoot(), "trustedServers").has(bucket);
    }

    /// Marks a server address as trusted without pinning a signing key.
    public synchronized boolean trustServer(String serverAddress) {
        String address = normalizeAddress(serverAddress);
        JsonObject root = readRoot();
        JsonObject servers = object(root, "trustedServers");
        JsonObject entry = new JsonObject();
        entry.addProperty("serverAddress", address);
        entry.addProperty("trustedAt", Instant.now().toString());
        servers.add(bucketFor(address), entry);
        root.add("trustedServers", servers);
        return writeRoot(root);
    }

    /// Forget one endpoint and its pins, including pins recorded by the old global key store.
    public synchronized boolean untrustServer(String serverAddress) {
        String address = normalizeAddress(serverAddress);
        String bucket = bucketFor(address);
        JsonObject root = readRoot();
        JsonObject servers = object(root, "trustedServers");
        servers.remove(bucket);
        servers.remove(hash(address));
        object(root, "trustedServerKeys").remove(bucket);
        object(root, "trustedKeys").entrySet().removeIf(entry -> belongsTo(entry.getValue(), address));
        return writeRoot(root);
    }

    /// A key ID is meaningful only within a particular server's namespace.
    public ServerKeys forServer(String address) {
        return new ServerKeys(normalizeAddress(address));
    }

    public final class ServerKeys {
        private final String address;
        private final String bucket;

        private ServerKeys(String address) {
            this.address = address;
            this.bucket = bucketFor(address);
        }

        public String trustedPublicKey(String keyId) {
            synchronized (PackSyncTrustStore.this) {
                return lookup(readRoot(), keyId);
            }
        }

        private String lookup(JsonObject root, String keyId) {
            JsonObject keys = object(object(root, "trustedServerKeys"), bucket);
            JsonElement entry = keys.get(keyId);
            if (entry == null) {
                entry = object(root, "trustedKeys").get(keyId);
                if (!belongsTo(entry, address)) return null;
            }
            return entry.isJsonObject() ? string(entry.getAsJsonObject(), "publicKey") : null;
        }

        /// Pin after verification. Existing pins require explicit removal before rotation.
        public boolean pin(String keyId, String publicKey, String fingerprint) {
            synchronized (PackSyncTrustStore.this) {
                JsonObject root = readRoot();
                String existing = lookup(root, keyId);
                if (existing != null) return existing.equals(publicKey);
                JsonObject endpoints = object(root, "trustedServerKeys");
                JsonObject keys = object(endpoints, bucket);
                JsonObject entry = new JsonObject();
                entry.addProperty("publicKey", publicKey);
                entry.addProperty("fingerprint", fingerprint);
                entry.addProperty("trustedAt", Instant.now().toString());
                keys.add(keyId, entry);
                endpoints.add(bucket, keys);
                root.add("trustedServerKeys", endpoints);
                return writeRoot(root);
            }
        }
    }

    /** Capture the persisted trust file before a bundle transaction mutates key pinning. */
    synchronized byte[] snapshotBytes() throws IOException {
        return Files.isRegularFile(file) ? Files.readAllBytes(file) : null;
    }

    /** Restore the persisted trust file after a rejected physical/runtime replacement. */
    synchronized void restoreBytes(byte[] snapshot) throws IOException {
        if (snapshot == null) {
            Files.deleteIfExists(file);
            return;
        }
        Files.createDirectories(file.getParent());
        Path temp = file.resolveSibling(file.getFileName() + ".rollback.tmp");
        try {
            Files.write(temp, snapshot);
            try {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static boolean belongsTo(JsonElement entry, String address) {
        if (entry == null || !entry.isJsonObject()) return false;
        try {
            return address.equals(normalizeAddress(string(entry.getAsJsonObject(), "serverAddress")));
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    private static String string(JsonObject root, String key) {
        JsonElement value = root.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
                ? value.getAsString() : null;
    }

    private static JsonObject object(JsonObject root, String key) {
        JsonElement value = root.get(key);
        return value != null && value.isJsonObject() ? value.getAsJsonObject() : new JsonObject();
    }

    private JsonObject readRoot() {
        if (!Files.isRegularFile(file)) return new JsonObject();
        try {
            JsonElement root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
            return root.isJsonObject() ? root.getAsJsonObject() : new JsonObject();
        } catch (Exception e) {
            NekoJS.LOGGER.warn("Failed to read pack sync trust store {}: {}", file, e.toString());
            return new JsonObject();
        }
    }

    private boolean writeRoot(JsonObject root) {
        try {
            Files.createDirectories(file.getParent());
            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(temp, root.toString(), StandardCharsets.UTF_8);
            try {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (Exception e) {
            NekoJS.LOGGER.warn("Failed to write pack sync trust store {}: {}", file, e.toString());
            return false;
        }
    }
}
