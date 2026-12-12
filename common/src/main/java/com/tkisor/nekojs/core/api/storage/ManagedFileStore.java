package com.tkisor.nekojs.core.api.storage;

import com.tkisor.nekojs.api.error.ApiInvocationException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BiFunction;
import java.util.function.Function;

/// Validates and replaces files under a single data root. The per-store lock includes codec calls;
/// it cannot prevent a native process from changing paths during traversal.
public final class ManagedFileStore {
    public record Format(String name, String pathForbidden, String ioError, String atomicWriteFailed,
                         String fileTooLarge, String sizeMessage) {}

    @FunctionalInterface
    public interface AtomicMover {
        void move(Path source, Path target) throws IOException;
    }

    public static void atomicReplace(Path source, Path target) throws IOException {
        Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    private final Path dataRoot;
    private final Format format;
    private final int maxBytes;
    private final AtomicMover atomicMover;
    private final ReentrantLock operationLock = new ReentrantLock();

    public ManagedFileStore(Path dataRoot, Format format, int maxBytes, AtomicMover atomicMover) {
        this.dataRoot = Objects.requireNonNull(dataRoot, "dataRoot").toAbsolutePath().normalize();
        this.format = Objects.requireNonNull(format, "format");
        this.maxBytes = maxBytes;
        this.atomicMover = Objects.requireNonNull(atomicMover, "atomicMover");
    }

    public <T> T read(String rawPath, BiFunction<ResolvedPath, byte[], T> decode) {
        operationLock.lock();
        try {
            ResolvedPath path = resolve(rawPath, "read");
            if (!Files.exists(dataRoot, LinkOption.NOFOLLOW_LINKS)) return null;
            Path root = validateRoot(path);
            Path target = root.resolve(path.relative());
            verifyExistingComponents(root, path);
            if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) return null;
            if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
                throw ioError(path, "read target is not a regular file", null);
            }
            return decode.apply(path, readBounded(target, path));
        } finally {
            operationLock.unlock();
        }
    }

    private byte[] readBounded(Path target, ResolvedPath path) {
        try (InputStream input = Files.newInputStream(target, LinkOption.NOFOLLOW_LINKS)) {
            byte[] content = input.readNBytes(maxBytes);
            if (input.read() != -1) throw fileTooLarge(path, null);
            return content;
        } catch (IOException error) {
            throw ioError(path, "file could not be read", error);
        }
    }

    public void write(String rawPath, Function<ResolvedPath, byte[]> encode) {
        operationLock.lock();
        try {
            ResolvedPath path = resolve(rawPath, "write");
            byte[] content = encode.apply(path);
            if (content.length > maxBytes) throw fileTooLarge(path, null);
            writeAtomic(path, content);
        } finally {
            operationLock.unlock();
        }
    }

    private void writeAtomic(ResolvedPath path, byte[] content) {
        Path root = createRoot(path);
        Path target = root.resolve(path.relative());
        Path temp = null;
        try {
            Path parent = createParentDirectories(root, path);
            verifyExistingComponents(root, path);
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)
                    && !Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
                throw ioError(path, "write target is not a regular file", null);
            }
            temp = Files.createTempFile(parent, ".nekojs-" + format.name().toLowerCase(Locale.ROOT) + "-", ".tmp");
            try (FileChannel channel = FileChannel.open(temp, StandardOpenOption.WRITE)) {
                ByteBuffer buffer = ByteBuffer.wrap(content);
                while (buffer.hasRemaining()) channel.write(buffer);
                channel.force(true);
            }
            verifyExistingComponents(root, path);
            try {
                atomicMover.move(temp, target);
            } catch (IOException error) {
                throw path.error(format.atomicWriteFailed(), format.name() + " file could not be atomically replaced", error);
            }
        } catch (IOException error) {
            throw ioError(path, "file could not be written", error);
        } finally {
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException ignored) {
                    // Cleanup failure does not weaken the atomic replacement guarantee.
                }
            }
        }
    }

    private ResolvedPath resolve(String rawPath, String operation) {
        if (rawPath == null || rawPath.isEmpty() || rawPath.indexOf('\\') >= 0 || rawPath.matches("^[A-Za-z]:.*")) {
            throw pathForbidden(rawPath, operation);
        }
        for (String segment : rawPath.split("/", -1)) {
            if (segment.isEmpty() || ".".equals(segment) || "..".equals(segment)) {
                throw pathForbidden(rawPath, operation);
            }
        }
        try {
            Path relative = Path.of(rawPath);
            if (relative.isAbsolute()) throw pathForbidden(rawPath, operation);
            return new ResolvedPath(rawPath, operation, relative);
        } catch (InvalidPathException error) {
            throw pathForbidden(rawPath, operation);
        }
    }

    private void verifyWorkspace(ResolvedPath path) throws IOException {
        Path workspace = dataRoot.getParent();
        if (workspace != null && Files.exists(workspace, LinkOption.NOFOLLOW_LINKS)
                && isLinkOrReparsePoint(workspace)) {
            throw pathForbidden(path.value(), path.operation());
        }
    }

    private Path createRoot(ResolvedPath path) {
        try {
            verifyWorkspace(path);
            Files.createDirectories(dataRoot);
            return validateRoot(path);
        } catch (IOException error) {
            throw ioError(path, "storage directory could not be created", error);
        }
    }

    private Path validateRoot(ResolvedPath path) {
        try {
            verifyWorkspace(path);
            if (isLinkOrReparsePoint(dataRoot)) throw pathForbidden(path.value(), path.operation());
            if (!Files.isDirectory(dataRoot, LinkOption.NOFOLLOW_LINKS)) {
                throw ioError(path, "storage root is not a directory", null);
            }
            return dataRoot.toRealPath();
        } catch (IOException error) {
            throw ioError(path, "storage root could not be verified", error);
        }
    }

    private Path createParentDirectories(Path root, ResolvedPath path) throws IOException {
        Path relative = path.relative();
        Path current = root;
        for (int index = 0; index < relative.getNameCount() - 1; index++) {
            current = current.resolve(relative.getName(index));
            if (Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
                if (isLinkOrReparsePoint(current)) throw pathForbidden(path.value(), path.operation());
                if (!Files.isDirectory(current, LinkOption.NOFOLLOW_LINKS)) {
                    throw ioError(path, "storage parent is not a directory", null);
                }
            } else {
                Files.createDirectory(current);
            }
        }
        return current;
    }

    private void verifyExistingComponents(Path root, ResolvedPath path) {
        Path current = root;
        for (Path segment : path.relative()) {
            current = current.resolve(segment);
            try {
                if (Files.exists(current, LinkOption.NOFOLLOW_LINKS) && isLinkOrReparsePoint(current)) {
                    throw pathForbidden(path.value(), path.operation());
                }
            } catch (IOException error) {
                throw ioError(path, "storage path could not be verified", error);
            }
        }
    }

    private static boolean isLinkOrReparsePoint(Path path) throws IOException {
        if (Files.isSymbolicLink(path)) return true;
        BasicFileAttributes attributes = Files.readAttributes(
                path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        return attributes.isOther();
    }

    private ApiInvocationException pathForbidden(String rawPath, String operation) {
        return new ApiInvocationException(format.pathForbidden(), format.name() + " path is not allowed",
                Map.of("path", rawPath == null ? "" : rawPath, "operation", operation));
    }

    private ApiInvocationException ioError(ResolvedPath path, String message, Throwable cause) {
        return path.error(format.ioError(), format.name() + " " + message, cause);
    }

    public ApiInvocationException fileTooLarge(ResolvedPath path, Throwable cause) {
        return new ApiInvocationException(format.fileTooLarge(), format.sizeMessage(),
                Map.of("path", path.value(), "operation", path.operation(), "limit", Integer.toString(maxBytes)), cause);
    }

    public record ResolvedPath(String value, String operation, Path relative) {
        public ApiInvocationException error(String code, String message, Throwable cause) {
            return new ApiInvocationException(code, message, Map.of("path", value, "operation", operation), cause);
        }
    }
}
