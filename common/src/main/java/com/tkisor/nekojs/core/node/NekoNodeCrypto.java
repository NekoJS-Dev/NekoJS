package com.tkisor.nekojs.core.node;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.Charset;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

/// Host backend for `node:crypto`: `randomUUID`, `randomBytes`, `createHash`, `createHmac`, and
/// `timingSafeEqual`.
///
/// Only pure computation primitives are exposed, with no I/O and no key material written to disk;
/// certificate, key file, and network APIs remain outside the script sandbox.
public final class NekoNodeCrypto {
    private final SecureRandom random = new SecureRandom();

    public String randomUUID() {
        return UUID.randomUUID().toString();
    }

    public NekoNodeBuffer randomBytes(int size) {
        if (size < 0) {
            throw new IllegalArgumentException("size must be non-negative: " + size);
        }
        NekoNodeBuffer.checkAllocSize(size);
        byte[] bytes = new byte[size];
        random.nextBytes(bytes);
        return new NekoNodeBuffer(bytes);
    }

    public NekoNodeDigest createHash(String algorithm) {
        String jcaName = digestAlgorithm(algorithm);
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance(jcaName);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalArgumentException("Unsupported digest algorithm: " + jcaName, e);
        }
        return new NekoNodeDigest(digest::update, digest::digest);
    }

    public NekoNodeDigest createHmac(String algorithm, NekoNodeBuffer key) {
        String jcaName = hmacAlgorithm(algorithm);
        byte[] keyBytes = key == null ? new byte[0] : key.bytes();
        Mac mac;
        try {
            mac = Mac.getInstance(jcaName);
            mac.init(new SecretKeySpec(keyBytes, jcaName));
        } catch (Exception e) {
            throw new IllegalArgumentException("Failed to initialize HMAC " + jcaName, e);
        }
        return new NekoNodeDigest(mac::update, mac::doFinal);
    }

    public boolean timingSafeEqual(NekoNodeBuffer a, NekoNodeBuffer b) {
        if (a == null || b == null || a.length() != b.length()) {
            throw new IllegalArgumentException("Input buffers must have the same length");
        }
        return MessageDigest.isEqual(a.bytes(), b.bytes());
    }

    static String digestAlgorithm(String algorithm) {
        String name = normalizeAlgorithm(algorithm);
        return switch (name) {
            case "md5" -> "MD5";
            case "sha1" -> "SHA-1";
            case "sha224" -> "SHA-224";
            case "sha256" -> "SHA-256";
            case "sha384" -> "SHA-384";
            case "sha512" -> "SHA-512";
            case "sha3256" -> "SHA3-256";
            case "sha3512" -> "SHA3-512";
            default -> throw new IllegalArgumentException("Unsupported digest algorithm: " + algorithm);
        };
    }

    static String hmacAlgorithm(String algorithm) {
        String name = normalizeAlgorithm(algorithm);
        return switch (name) {
            case "md5" -> "HmacMD5";
            case "sha1" -> "HmacSHA1";
            case "sha224" -> "HmacSHA224";
            case "sha256" -> "HmacSHA256";
            case "sha384" -> "HmacSHA384";
            case "sha512" -> "HmacSHA512";
            default -> throw new IllegalArgumentException("Unsupported HMAC algorithm: " + algorithm);
        };
    }

    private static String normalizeAlgorithm(String algorithm) {
        return String.valueOf(algorithm == null ? "" : algorithm).toLowerCase(Locale.ROOT).replace("-", "");
    }

    /// Stateful hash/HMAC handle: `update*` chains to accumulate input and `digest*` finalizes and
    /// resets the underlying JCA primitive, matching Node semantics.
    public static final class NekoNodeDigest {
        private final Consumer<byte[]> updater;
        private final Supplier<byte[]> finalizer;

        NekoNodeDigest(Consumer<byte[]> updater, Supplier<byte[]> finalizer) {
            this.updater = updater;
            this.finalizer = finalizer;
        }

        public NekoNodeDigest updateBuffer(NekoNodeBuffer data) {
            updater.accept(data == null ? new byte[0] : data.bytes());
            return this;
        }

        public NekoNodeDigest updateString(String data, String encoding) {
            Charset charset = NekoNodeBuffer.charset(encoding);
            updater.accept(String.valueOf(data == null ? "" : data).getBytes(charset));
            return this;
        }

        public NekoNodeBuffer digestBuffer() {
            return new NekoNodeBuffer(finalizer.get());
        }

        public String digestString(String encoding) {
            return new NekoNodeBuffer(finalizer.get()).toString(encoding);
        }
    }
}
