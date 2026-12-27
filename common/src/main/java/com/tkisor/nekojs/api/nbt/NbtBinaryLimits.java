package com.tkisor.nekojs.api.nbt;

/// Resource limits for NBT binary encoding and decoding. Both fields must be positive.
///
/// @param maxCompressedBytes maximum size in bytes after compression
/// @param maxDecodedBytes maximum uncompressed wire size and native reader allocation budget,
///                        including object overhead and in-memory string storage
public record NbtBinaryLimits(int maxCompressedBytes, long maxDecodedBytes) {
    /// Defaults to 3 MiB compressed and 8 MiB decoded.
    public static final NbtBinaryLimits DEFAULT = new NbtBinaryLimits(3 * 1_048_576, 8L * 1_048_576);

    public NbtBinaryLimits {
        if (maxCompressedBytes <= 0) throw new IllegalArgumentException("maxCompressedBytes must be positive");
        if (maxDecodedBytes <= 0) throw new IllegalArgumentException("maxDecodedBytes must be positive");
    }
}
