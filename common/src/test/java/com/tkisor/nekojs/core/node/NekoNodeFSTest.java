package com.tkisor.nekojs.core.node;

import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.UnmappableCharacterException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class NekoNodeFSTest {
    private final NekoNodeFS fs = new NekoNodeFS(SandboxConfig.defaultConfig());
    private Path oversizedFile;

    @BeforeAll
    static void bindPaths() {
        TestPlatformInit.ensureInitialized();
    }

    @AfterEach
    void cleanup() throws IOException {
        if (oversizedFile != null) {
            Files.deleteIfExists(oversizedFile);
        }
    }

    @Test
    void encodedBytesAndTextUseTheirOwnFileWriters() throws IOException {
        Path root = NekoJSPaths.get().root();
        Files.createDirectories(root);
        Path file = Files.createTempFile(root, "node-encoding-", ".txt");
        try {
            String name = file.toString();
            fs.writeFile(name, "caf\u00e9", "utf8", false, false);
            assertEquals("caf\u00e9", fs.readFileString(name, "utf8"));
            assertThrows(UnmappableCharacterException.class, () -> fs.writeFile(name, "\u00e9", "ascii", false, false));
            fs.writeFile(name, "wyg_", "base64url", false, false);
            assertEquals("c3283f", fs.readFileString(name, "hex"));
        } finally {
            Files.deleteIfExists(file);
        }
    }

    @Test
    void unixStatReadsChangeTimeIndependentlyOfModificationTime() throws IOException {
        Path root = NekoJSPaths.get().root();
        assumeTrue(root.getFileSystem().supportedFileAttributeViews().contains("unix"));
        Files.createDirectories(root);
        Path file = Files.createTempFile(root, "node-stat-", ".txt");
        try {
            Files.setLastModifiedTime(file, FileTime.fromMillis(1234567890000L));
            NekoNodeStats stat = fs.stat(file.toString());
            assertEquals(Files.getLastModifiedTime(file).toMillis(), stat.mtimeMs());
            assertEquals(((FileTime) Files.getAttribute(file, "unix:ctime")).toMillis(), stat.ctimeMs());
        } finally {
            Files.deleteIfExists(file);
        }
    }

    @Test
    void readFileBufferRejectsFilesLargerThanAllocationCap() throws IOException {
        Path root = NekoJSPaths.get().root();
        Files.createDirectories(root);
        oversizedFile = root.resolve("neko-node-fs-oversized-" + System.nanoTime() + ".bin");
        // RandomAccessFile.setLength extends the file without eagerly writing 256 MiB of zeros on NTFS.
        try (RandomAccessFile raf = new RandomAccessFile(oversizedFile.toFile(), "rw")) {
            raf.setLength(NekoNodeBuffer.MAX_ALLOC_BYTES + 1L);
        }

        IOException error = assertThrows(IOException.class,
                () -> fs.readFileBuffer(oversizedFile.toString()));
        assertTrue(error.getMessage().contains("too large"),
                "message should explain the allocation cap, got: " + error.getMessage());
    }

    @Test
    void readFileStringRejectsFilesLargerThanAllocationCap() throws IOException {
        Path root = NekoJSPaths.get().root();
        Files.createDirectories(root);
        Path file = root.resolve("neko-node-fs-oversized-string-" + System.nanoTime() + ".bin");
        try {
            try (RandomAccessFile raf = new RandomAccessFile(file.toFile(), "rw")) {
                raf.setLength(NekoNodeBuffer.MAX_ALLOC_BYTES + 1L);
            }

            IOException error = assertThrows(IOException.class,
                    () -> fs.readFileString(file.toString(), "utf8"));
            assertTrue(error.getMessage().contains("too large"),
                    "message should explain the allocation cap, got: " + error.getMessage());
        } finally {
            Files.deleteIfExists(file);
        }
    }

    @Test
    void readFileBufferAndStringReadSmallFiles() throws IOException {
        Path root = NekoJSPaths.get().root();
        Files.createDirectories(root);
        Path small = root.resolve("neko-node-fs-small-" + System.nanoTime() + ".bin");
        try {
            Files.writeString(small, "hello");
            assertEquals("hello", fs.readFileString(small.toString(), "utf8"));
            assertEquals('h', fs.readFileBuffer(small.toString()).get(0));
        } finally {
            Files.deleteIfExists(small);
        }
    }
}
