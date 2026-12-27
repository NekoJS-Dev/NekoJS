package com.tkisor.nekojs.core.node;

import java.io.File;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Host bridge backing the Node.js {@code path} built-in module, including POSIX and Win32 helpers.
 */
public final class NekoNodePath {
    private final Supplier<String> cwd;

    public NekoNodePath() {
        this(() -> Path.of("").toAbsolutePath().toString());
    }

    NekoNodePath(Supplier<String> cwd) {
        this.cwd = cwd;
    }

    public String sep() {
        return File.separator;
    }

    public String delimiter() {
        return File.pathSeparator;
    }

    public String join(String... parts) {
        return normalize(String.join(sep(), clean(parts)));
    }

    public String resolve(String... parts) {
        Path path = Paths.get(cwd.get());
        if (parts != null) {
            for (String part : parts) {
                if (part == null || part.isEmpty()) continue;
                Path candidate = Paths.get(part);
                path = candidate.isAbsolute() ? candidate : path.resolve(candidate);
            }
        }
        return path.toAbsolutePath().normalize().toString();
    }

    public String normalize(String path) {
        if (path == null || path.isEmpty()) return ".";
        String normalized = Paths.get(path).normalize().toString();
        return normalized.isEmpty() ? "." : normalized;
    }

    public String dirname(String path) {
        Path parsed = Paths.get(path == null ? "" : path);
        Path parent = parsed.getParent();
        if (parent != null) return parent.toString();
        return parsed.getRoot() == null ? "." : parsed.getRoot().toString();
    }

    public String basename(String path) {
        Path fileName = Paths.get(path == null ? "" : path).getFileName();
        return fileName == null ? "" : fileName.toString();
    }

    public String basename(String path, String suffix) {
        String base = basename(path);
        if (suffix != null && !suffix.isEmpty() && base.endsWith(suffix)) {
            return base.substring(0, base.length() - suffix.length());
        }
        return base;
    }

    public String extname(String path) {
        String base = basename(path);
        int dot = base.lastIndexOf('.');
        return dot <= 0 ? "" : base.substring(dot);
    }

    public String relative(String from, String to) {
        Path source = Path.of(resolve(from));
        Path target = Path.of(resolve(to));
        return Objects.equals(source.getRoot(), target.getRoot()) ? source.relativize(target).toString() : target.toString();
    }

    public boolean isAbsolute(String path) {
        return path != null && Paths.get(path).isAbsolute();
    }

    public PathParts parse(String path) {
        String value = path == null ? "" : path;
        Path parsed = Paths.get(value);
        String root = parsed.getRoot() == null ? "" : parsed.getRoot().toString();
        String dir = dirname(value);
        String base = basename(value);
        String ext = extname(value);
        String name = ext.isEmpty() ? base : base.substring(0, base.length() - ext.length());
        return new PathParts(root, dir, base, ext, name);
    }

    public Posix posix() {
        return new Posix();
    }

    public Win32 win32() {
        return new Win32();
    }

    /// Parsed components of a filesystem path returned by `path.parse()`.
    public record PathParts(String root, String dir, String base, String ext, String name) {}

    public static final class Posix {
        public String join(String... parts) { return normalize(String.join("/", clean(parts))); }
        public String normalize(String path) { return normalizeSeparated(path, "/"); }
        public String dirname(String path) { String value = normalize(path); int index = value.lastIndexOf('/'); return index < 0 ? "." : (index == 0 ? "/" : value.substring(0, index)); }
        public String basename(String path) { String value = normalize(path); int index = value.lastIndexOf('/'); return index < 0 ? value : value.substring(index + 1); }
        public String extname(String path) { String base = basename(path); int dot = base.lastIndexOf('.'); return dot <= 0 ? "" : base.substring(dot); }
    }

    public static final class Win32 {
        public String join(String... parts) { return normalize(String.join("\\", clean(parts))); }
        public String normalize(String path) { return normalizeSeparated(path, "\\"); }
        public String dirname(String path) {
            String value = normalize(path);
            if ("\\".equals(value) || value.matches("^[A-Za-z]:\\\\?$")) return value;
            int index = value.lastIndexOf('\\');
            if (index < 0) {
                return value.length() >= 2 && Character.isLetter(value.charAt(0)) && value.charAt(1) == ':'
                        ? value.substring(0, 2)
                        : ".";
            }
            if (index == 0) return "\\";
            if (index == 2 && Character.isLetter(value.charAt(0)) && value.charAt(1) == ':') {
                return value.substring(0, 3);
            }
            return value.substring(0, index);
        }
        public String basename(String path) { String value = normalize(path); int index = value.lastIndexOf('\\'); return index < 0 ? value : value.substring(index + 1); }
        public String extname(String path) { String base = basename(path); int dot = base.lastIndexOf('.'); return dot <= 0 ? "" : base.substring(dot); }
        public boolean isAbsolute(String path) { return path != null && (path.startsWith("\\") || path.matches("^[A-Za-z]:[/\\\\].*")); }
    }

    private static String[] clean(String[] parts) {
        if (parts == null) return new String[0];
        List<String> values = new ArrayList<>();
        for (String part : parts) {
            if (part != null && !part.isEmpty()) values.add(part);
        }
        return values.toArray(String[]::new);
    }

    private static String normalizeSeparated(String path, String separator) {
        if (path == null || path.isEmpty()) return ".";
        String unified = "\\".equals(separator) ? path.replace("\\", "/") : path;
        String drivePrefix = "";
        if ("\\".equals(separator) && unified.length() >= 2
                && Character.isLetter(unified.charAt(0)) && unified.charAt(1) == ':') {
            drivePrefix = unified.substring(0, 2);
            unified = unified.substring(2);
        }
        boolean absolute = unified.startsWith("/");
        List<String> result = new ArrayList<>();
        for (String part : unified.split("/+")) {
            if (part.isEmpty() || ".".equals(part)) continue;
            if ("..".equals(part)) {
                if (!result.isEmpty() && !"..".equals(result.getLast())) result.removeLast();
                else if (!absolute) result.add(part);
            } else {
                result.add(part);
            }
        }
        String joined = String.join(separator, result);
        if (absolute) joined = separator + joined;
        if (!drivePrefix.isEmpty()) {
            return drivePrefix + (joined.isEmpty() ? "." : joined);
        }
        return joined.isEmpty() ? (absolute ? separator : ".") : joined;
    }
}
