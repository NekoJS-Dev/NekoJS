package com.tkisor.nekojs.core.util;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Objects;

/// Low-level atomic file write utility with optional fsync and strict fail-closed move semantics.
public final class AtomicFiles {

    private AtomicFiles() {
    }

    /// Writes `bytes` to a sibling temporary file in `target`'s directory, optionally flushes to
    /// disk with `FileChannel.force(true)`, and atomically replaces `target`.
    ///
    /// Fails closed by propagating any `IOException` (including `AtomicMoveNotSupportedException`)
    /// rather than silently degrading to a non-atomic replace.
    public static void writeBytes(Path target, byte[] bytes, String tempPrefix, boolean fsync) throws IOException {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(bytes, "bytes");
        Objects.requireNonNull(tempPrefix, "tempPrefix");

        Path normalizedTarget = target.toAbsolutePath().normalize();
        Path parent = normalizedTarget.getParent();
        Path tempFile = null;
        try {
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Path tempDir = parent != null ? parent : Path.of(".");
            tempFile = Files.createTempFile(tempDir, tempPrefix, ".tmp");
            try (FileChannel channel = FileChannel.open(
                    tempFile, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
                ByteBuffer buffer = ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) {
                    channel.write(buffer);
                }
                if (fsync) {
                    channel.force(true);
                }
            }
            Files.move(
                    tempFile,
                    normalizedTarget,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
            );
            tempFile = null;
        } finally {
            if (tempFile != null) {
                try {
                    Files.deleteIfExists(tempFile);
                } catch (IOException ignored) {
                    // Best-effort cleanup of temp file if write or atomic move failed.
                }
            }
        }
    }
}
