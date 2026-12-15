package com.tkisor.nekojs.probe;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.util.Map;
import java.util.List;
import org.junit.jupiter.api.Assumptions;

import static org.junit.jupiter.api.Assertions.*;

/// Checks in-place updates to probe output, including unchanged files, stale entries
/// and writes blocked by a file mapping.
class ProbeOutputCommitterTest {

    @Test
    void writesNewFilesAndCreatesNestedDirs(@TempDir Path tmp) throws Exception {
        Path out = tmp.resolve("typescript");

        var report = ProbeOutputCommitter.commitInPlace(out, Map.of(
                "index.d.ts", "root",
                "@package/net/minecraft/index.d.ts", "nested"));

        assertEquals("root", Files.readString(out.resolve("index.d.ts")));
        assertEquals("nested", Files.readString(out.resolve("@package/net/minecraft/index.d.ts")));
        assertEquals(2, report.written());
        assertEquals(0, report.unchanged());
        assertTrue(report.warnings().isEmpty());
    }

    @Test
    void unchangedFilesAreNotTouched(@TempDir Path tmp) throws Exception {
        Path out = tmp.resolve("typescript");
        ProbeOutputCommitter.commitInPlace(out, Map.of("a.d.ts", "same", "b.d.ts", "before"));
        Path untouched = out.resolve("a.d.ts");
        FileTime stamp = FileTime.fromMillis(1_000_000_000L);
        Files.setLastModifiedTime(untouched, stamp);

        var report = ProbeOutputCommitter.commitInPlace(out, Map.of("a.d.ts", "same", "b.d.ts", "after"));

        // Identical content is not rewritten: this saves an editor reload and avoids competing with the
        // language service for the file lock.
        assertEquals(stamp, Files.getLastModifiedTime(untouched));
        assertEquals("after", Files.readString(out.resolve("b.d.ts")));
        assertEquals(1, report.written());
        assertEquals(1, report.unchanged());
    }

    @Test
    void staleFilesAndEmptyDirsAreRemoved(@TempDir Path tmp) throws Exception {
        Path out = tmp.resolve("typescript");
        ProbeOutputCommitter.commitInPlace(out, Map.of(
                "keep.d.ts", "keep",
                "gone/old.d.ts", "gone"));

        var report = ProbeOutputCommitter.commitInPlace(out, Map.of("keep.d.ts", "keep"));

        assertTrue(Files.exists(out.resolve("keep.d.ts")));
        assertFalse(Files.exists(out.resolve("gone/old.d.ts")), "本次不再产出的文件必须删掉");
        assertFalse(Files.exists(out.resolve("gone")), "空目录一并清理");
        assertEquals(1, report.deleted());
    }

    @Test
    void leftoverStagingAndOldDirsFromTheDirectorySwapEraAreCleanedUp(@TempDir Path tmp) throws Exception {
        Path out = tmp.resolve("typescript");
        Files.createDirectories(tmp.resolve("typescript.staging/@package"));
        Files.writeString(tmp.resolve("typescript.staging/@package/x.d.ts"), "half");
        Files.createDirectories(tmp.resolve("typescript.old"));
        Files.writeString(tmp.resolve("typescript.old/y.d.ts"), "old");

        var report = ProbeOutputCommitter.commitInPlace(out, Map.of("a.d.ts", "a"));

        assertFalse(Files.exists(tmp.resolve("typescript.staging")));
        assertFalse(Files.exists(tmp.resolve("typescript.old")));
        assertTrue(report.warnings().isEmpty());
    }

    @Test
    void escapingRelativePathIsRejectedBeforeWriting(@TempDir Path tmp) throws Exception {
        Path out = tmp.resolve("typescript");

        // firstIllegalRelativePath is the first check; commitInPlace rejects an illegal path again itself.
        assertEquals("../evil.d.ts",
                ProbeOutputCommitter.firstIllegalRelativePath(List.of("ok.d.ts", "../evil.d.ts")));
        assertThrows(IOException.class,
                () -> ProbeOutputCommitter.commitInPlace(out, Map.of("../evil.d.ts", "boom")));
        assertFalse(Files.exists(tmp.resolve("evil.d.ts")));
    }

    @Test
    void illegalRelativePathsAreDetected() {
        assertNull(ProbeOutputCommitter.firstIllegalRelativePath(
                List.of("a.d.ts", "@package/net/index.d.ts")));
        assertEquals("", ProbeOutputCommitter.firstIllegalRelativePath(List.of("")));
        assertEquals("a/../../b", ProbeOutputCommitter.firstIllegalRelativePath(List.of("a/../../b")));
    }

    @Test
    void utf8ContentRoundTrips(@TempDir Path tmp) throws Exception {
        Path out = tmp.resolve("typescript");
        String content = "/** 中文注释 `#${RegistryTypes.ItemTag}` */\n";

        ProbeOutputCommitter.commitInPlace(out, Map.of("doc.d.ts", content));

        assertEquals(content, Files.readString(out.resolve("doc.d.ts"), StandardCharsets.UTF_8));
        // The second sync must report the file unchanged, which shows the comparison uses UTF-8 bytes
        // rather than the platform default encoding.
        assertEquals(1, ProbeOutputCommitter.commitInPlace(out, Map.of("doc.d.ts", content)).unchanged());
    }

    @Test
    void deleteRecursiveIsNoOpForAbsentAndRemovesTree(@TempDir Path tmp) throws Exception {
        assertDoesNotThrow(() -> ProbeOutputCommitter.deleteRecursive(tmp.resolve("absent")));

        Path tree = tmp.resolve("tree");
        Files.createDirectories(tree.resolve("a/b"));
        Files.writeString(tree.resolve("a/b/leaf.txt"), "x");
        Files.writeString(tree.resolve("root.txt"), "x");

        ProbeOutputCommitter.deleteRecursive(tree);
        assertFalse(Files.exists(tree));
    }

    // Windows can block truncation or deletion while a file is memory-mapped.
    private static boolean windows() {
        return System.getProperty("os.name", "").toLowerCase().contains("win");
    }

    private static MappedByteBuffer holdMapping(Path file) throws IOException {
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ)) {
            return channel.map(FileChannel.MapMode.READ_ONLY, 0, Files.size(file));
        }
    }

    /// Tries to unmap the file explicitly before `@TempDir` cleanup.
    private static void releaseMapping(MappedByteBuffer buffer) {
        try {
            Class<?> unsafeClass = Class.forName("sun.misc.Unsafe");
            Field theUnsafe = unsafeClass.getDeclaredField("theUnsafe");
            theUnsafe.setAccessible(true);
            Object unsafe = theUnsafe.get(null);
            unsafeClass.getMethod("invokeCleaner", ByteBuffer.class).invoke(unsafe, buffer);
        } catch (ReflectiveOperationException | RuntimeException cleanupFailed) {
            // Garbage collection may release the mapping too late for temporary directory cleanup.
            System.gc();
        }
    }

    @Test
    void lockedWriteFailsWithActionableMessageAfterRetries(@TempDir Path tmp) throws Exception {
        Assumptions.assumeTrue(windows(), "mapped-file locking is Windows semantics");

        Path out = tmp.resolve("typescript");
        Path locked = out.resolve("locked.d.ts");
        Files.createDirectories(out);
        Files.writeString(locked, "old");
        MappedByteBuffer mapping = holdMapping(locked);
        try {
            IOException failure = assertThrows(IOException.class, () ->
                    ProbeOutputCommitter.commitInPlace(out, Map.of("locked.d.ts", "new")));

            assertTrue(failure.getMessage().contains("locked by another process"),
                    "message must tell the user what holds the file: " + failure.getMessage());
            assertTrue(failure.getMessage().contains("locked.d.ts"),
                    "message must name the locked file: " + failure.getMessage());
            assertTrue(failure.getMessage().contains("/nekojs probe"),
                    "message must tell the user how to retry: " + failure.getMessage());
            assertNotNull(failure.getCause(), "底层错误（含『用户映射区域』字样）保留在 cause 里");
            assertEquals("old", Files.readString(locked), "被锁文件必须保持旧内容，不能半写");
        } finally {
            releaseMapping(mapping);
        }
    }
}
