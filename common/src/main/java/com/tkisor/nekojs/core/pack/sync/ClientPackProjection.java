package com.tkisor.nekojs.core.pack.sync;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.core.pack.ScriptPackManifest;
import com.tkisor.nekojs.core.pack.tool.PackTools;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/// The offline signer and the server must select exactly the same public metadata and files.
/// Full local archives keep their own manifest and content hash.
record ClientPackProjection(JsonObject manifest, List<PackContentFile> files) {
    private static final List<String> DIRECTORIES = List.of("client_scripts", "assets");
    private static final Set<String> METADATA = Set.of("id", "name", "version", "description",
            "authors", "enabled", "clientSync", "signature");
    private static final Set<String> DESCRIPTOR = Set.of("formatVersion", "entries", "capabilities",
            "dependencies", "environment");

    static JsonObject readManifest(Path root) throws IOException {
        Path path = root.resolve(ScriptPackManifest.FILE_NAME);
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)
                || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("[NEKO-1016] Missing or linked package directory or manifest: " + root);
        }
        try (var stream = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            byte[] raw = stream.readNBytes(PackSyncClient.MAX_MANIFEST_BYTES + 1);
            if (raw.length > PackSyncClient.MAX_MANIFEST_BYTES) {
                throw new IOException("[NEKO-1016] Package manifest is too large: " + path);
            }
            return JsonParser.parseString(new String(raw, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    static ClientPackProjection read(Path root, JsonObject source, String id) throws IOException {
        JsonObject client = new JsonObject();
        boolean versioned = source.has("formatVersion");
        // Preserve source key order for existing client-only signatures.
        source.entrySet().forEach(entry -> {
            String name = entry.getKey();
            if (METADATA.contains(name) || versioned && DESCRIPTOR.contains(name)) {
                client.add(name, entry.getValue().deepCopy());
            }
        });
        client.addProperty("id", id);
        if (versioned) {
            client.getAsJsonObject("entries").keySet().retainAll(Set.of("client"));
            if (client.has("capabilities")) {
                var capabilities = client.getAsJsonObject("capabilities");
                boolean changed = capabilities.keySet().retainAll(Set.of("provides", "requires", "client"));
                if (changed && capabilities.size() == 0) client.remove("capabilities");
            }
        }
        if (client.has("signature")) {
            // A malformed signature must never turn into an unsigned projection.
            if (!client.get("signature").isJsonObject()) {
                throw new IOException("[NEKO-3016] Invalid client signature block");
            }
            var signature = client.getAsJsonObject("signature");
            signature.keySet().retainAll(Set.of("algorithm", "keyId", "publicKey", "signature"));
        }
        var descriptor = ScriptPackManifest.parse(client, id).descriptor();
        var files = PackTools.readFiles(root, DIRECTORIES, 0);
        if (descriptor != null) {
            Set<String> names = files.stream().map(PackContentFile::relativePath).collect(Collectors.toSet());
            for (String entry : descriptor.entries().getOrDefault(ScriptType.CLIENT, List.of())) {
                if (!names.contains("client_scripts/" + entry)) {
                    throw new IOException("[NEKO-1016] Missing client entry: " + entry);
                }
            }
        }
        return new ClientPackProjection(client, files);
    }

    static boolean isClientPath(String relativePath) {
        int slash = relativePath.indexOf('/');
        if (slash <= 0 || !DIRECTORIES.contains(relativePath.substring(0, slash))) return false;
        try {
            PackTools.validatePath(relativePath, false);
            return true;
        } catch (IOException invalid) {
            return false;
        }
    }
}
