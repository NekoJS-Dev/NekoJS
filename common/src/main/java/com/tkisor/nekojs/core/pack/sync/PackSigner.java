package com.tkisor.nekojs.core.pack.sync;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.tkisor.nekojs.core.pack.ScriptPackManifest;
import com.tkisor.nekojs.core.pack.ScriptPackScope;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.util.List;

/**
 * Signs packs with Ed25519 through JDK {@code java.security}. Used by tests and by offline signing
 * tools for pack authors; the server only passes along the signature block embedded in the manifest,
 * and signing happens in the packaging step.
 */
public final class PackSigner {

    private PackSigner() {}

    public static KeyPair generateKeyPair() {
        try {
            return KeyPairGenerator.getInstance(PackSignaturePayload.ALGORITHM).generateKeyPair();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Ed25519 unavailable", e);
        }
    }

    /// Signs only the public client projection. Checks the supplied key pair before replacing
    /// manifest.json atomically. The private key is never stored in the package.
    public static Path signClient(String keyId, KeyPair keyPair, ScriptPackScope scope, Path root) throws IOException {
        if (keyId == null || keyId.isBlank() || (scope != ScriptPackScope.GLOBAL && scope != ScriptPackScope.WORLD)) {
            throw new IOException("[NEKO-1018] Client signing requires a key ID and GLOBAL or WORLD scope");
        }
        root = root.toAbsolutePath().normalize();
        JsonObject source = ClientPackProjection.readManifest(root);
        source.remove("signature");
        String fallback = ScriptPackManifest.sanitizeId(root.getFileName().toString());
        var manifest = ScriptPackManifest.parse(source, fallback);
        String id = ScriptPackManifest.sanitizeId(manifest.id());
        String syncId = scope.idSegment() + ":" + id;
        var client = ClientPackProjection.read(root, source, id);
        if (client.files().isEmpty() || !manifest.clientSync()) {
            throw new IOException("[NEKO-1018] No client content to distribute or clientSync is disabled");
        }
        JsonObject signature = sign(keyId, keyPair, syncId, scope.name(), client.manifest().toString(), client.files());
        client.manifest().add("signature", signature);
        if (!PackSignatureVerifier.verify(syncId, scope.name(), client.manifest().toString(), client.files(), false, null).valid()) {
            throw new IOException("[NEKO-1018] The Ed25519 public and private keys do not match");
        }
        source.add("signature", signature);
        String signed = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().serializeNulls().create().toJson(source) + "\n";
        if (signed.getBytes(StandardCharsets.UTF_8).length > PackSyncClient.MAX_MANIFEST_BYTES) {
            throw new IOException("[NEKO-1018] Signed package manifest exceeds the size limit");
        }
        Path target = root.resolve(ScriptPackManifest.FILE_NAME);
        Path stage = Files.createTempFile(root, ".nekojs-sign-", ".tmp");
        try {
            Files.writeString(stage, signed, StandardCharsets.UTF_8);
            return Files.move(stage, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(stage);
        }
    }

    /**
     * Encodes an X.509/SPKI public key as base64, the manifest {@code signature.publicKey} format.
     */
    public static String encodePublicKey(PublicKey publicKey) {
        return PackSignaturePayload.encodeBase64(publicKey.getEncoded());
    }

    /**
     * Signs a pack snapshot and returns the signature block to embed in the manifest:
     * {@code {algorithm, keyId, publicKey, signature}}.
     */
    public static JsonObject sign(
        String keyId,
        KeyPair keyPair,
        String syncId,
        String scopeName,
        String manifestJson,
        List<PackContentFile> files
    ) {
        byte[] payload = PackSignaturePayload.build(syncId, scopeName, manifestJson, files);
        byte[] signature;
        try {
            Signature instance = Signature.getInstance(PackSignaturePayload.ALGORITHM);
            instance.initSign(keyPair.getPrivate());
            instance.update(payload);
            signature = instance.sign();
        } catch (Exception e) {
            throw new IllegalStateException("Failed to sign pack " + syncId, e);
        }
        JsonObject block = new JsonObject();
        block.addProperty("algorithm", PackSignaturePayload.ALGORITHM);
        block.addProperty("keyId", keyId);
        block.addProperty("publicKey", encodePublicKey(keyPair.getPublic()));
        block.addProperty("signature", PackSignaturePayload.encodeBase64(signature));
        return block;
    }

    /**
     * Compatibility overload: signs with the private key alone; the caller encodes and embeds the public
     * key separately.
     */
    public static JsonObject sign(
        String keyId,
        PrivateKey privateKey,
        PublicKey publicKey,
        String syncId,
        String scopeName,
        String manifestJson,
        List<PackContentFile> files
    ) {
        return sign(keyId, new KeyPair(publicKey, privateKey), syncId, scopeName, manifestJson, files);
    }
}
