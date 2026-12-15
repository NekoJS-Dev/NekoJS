package com.tkisor.nekojs.core.fs;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.core.ScriptFilePolicy;
import com.tkisor.nekojs.core.pack.ScriptPackRegistry;
import com.tkisor.nekojs.platform.Platform;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Set;

/// Immutable paths and containment checks for a game directory. Use [#get()] for the active game.
public final class NekoJSPaths {

    private static volatile NekoJSPaths INSTANCE;

    public static NekoJSPaths get() {
        NekoJSPaths inst = INSTANCE;
        if (inst == null) {
            synchronized (NekoJSPaths.class) {
                inst = INSTANCE;
                if (inst == null) {
                    INSTANCE = inst = fromGameDir(Platform.getGameDir());
                }
            }
        }
        return inst;
    }

    public static NekoJSPaths fromGameDir(Path gameDir) {
        return new NekoJSPaths(Objects.requireNonNull(gameDir, "gameDir"));
    }

    /* ================= Instance state ================= */
    private final Path gameDir;
    private final Path root;
    private final Path startupScripts;
    private final Path serverScripts;
    private final Path clientScripts;
    private final Path testScripts;
    private final Path probeDir;
    private final Path nodeModules;
    private final Path config;
    private final Path readme;
    private final Path engineConfig;
    private final Path legacyEngineConfig;
    private final Path probeConfig;
    private final Path assets;
    private final Path data;
    private final Path packsRoot;
    private final Path serverPacks;
    private final Set<Path> scriptRoots;

    private NekoJSPaths(Path gameDir) {
        // Resolve aliases once so all derived paths use the same base.
        this.gameDir = toRealForm(gameDir.toAbsolutePath().normalize());
        this.root = this.gameDir.resolve("nekojs");
        this.startupScripts = root.resolve("startup_scripts");
        this.serverScripts = root.resolve("server_scripts");
        this.clientScripts = root.resolve("client_scripts");
        this.testScripts = root.resolve("test_scripts");
        this.probeDir = this.gameDir.resolve(".neko_probe");
        this.nodeModules = root.resolve("node_modules");
        this.config = root.resolve("config");
        this.readme = root.resolve("README.txt");
        this.engineConfig = config.resolve("engine.toml");
        this.legacyEngineConfig = this.gameDir.resolve("config").resolve("nekojs-engine.toml");
        this.probeConfig = config.resolve("probe.toml");
        this.assets = root.resolve("assets");
        this.data = root.resolve("data");
        this.packsRoot = root.resolve(ScriptPackRegistry.GLOBAL_PACKS_DIR);
        this.serverPacks = root.resolve("server_packs");
        this.scriptRoots = Set.of(startupScripts, serverScripts, clientScripts, testScripts);
    }

    /* ================= Instance getters ================= */
    public Path gameDir() { return gameDir; }
    public Path root() { return root; }
    public Path startupScripts() { return startupScripts; }
    public Path serverScripts() { return serverScripts; }
    public Path clientScripts() { return clientScripts; }
    public Path testScripts() { return testScripts; }
    public Path probeDir() { return probeDir; }
    public Path nodeModules() { return nodeModules; }
    public Path config() { return config; }
    public Path readme() { return readme; }
    public Path engineConfig() { return engineConfig; }
    /** Old engine config location {@code <gamedir>/config/nekojs-engine.toml} (read-only migration fallback only). */
    public Path legacyEngineConfig() { return legacyEngineConfig; }
    public Path probeConfig() { return probeConfig; }
    public Path assets() { return assets; }
    public Path data() { return data; }
    /** Script pack root {@code <gamedir>/nekojs/packs/} (WORLD packs live with the save, not here). */
    public Path packsRoot() { return packsRoot; }
    /**
     * Client cache of script packs sent by a server: {@code <gamedir>/nekojs/server_packs/},
     * bucketed by a hash of the server address.
     */
    public Path serverPacks() { return serverPacks; }

    /* ================= Instance path setup ================= */
    public void initFolders() {
        ensureDir(root);
        ensureDir(startupScripts);
        ensureDir(serverScripts);
        ensureDir(clientScripts);
        ensureDir(testScripts);
        ensureDir(config);
        ensureDir(probeDir);
        ensureDir(nodeModules);
        ensureDir(assets);
        ensureDir(data);
    }

    /* ================= Path checks (instance methods) ================= */

    /// Returns the comparison form used to relativize existing and not-yet-created paths.
    public static Path canonicalForm(Path path) {
        return canonicalSplicedForm(path);
    }

    /// Tests whether `path` is at or below `root`, resolving aliases on both sides
    /// so callers can compare paths returned by [#verifyInsideGameDir] with a logical root.
    public static boolean isInside(Path path, Path root) {
        return canonicalForm(path).startsWith(canonicalForm(root));
    }

    public Path verifyInsideGameDir(Path path) throws IOException {
        return verifyInsideRoot(path, gameDir);
    }

    public Path verifyInsideGameDirForCreate(Path path) throws IOException {
        return verifyInsideRootForCreate(path, gameDir);
    }

    public Path verifyInsideNekoRoot(Path path) throws IOException {
        return verifyInsideRoot(path, root);
    }

    public Path verifyInsideNekoRootForCreate(Path path) throws IOException {
        return verifyInsideRootForCreate(path, root);
    }

    public Path resolveGamePath(String path, Path currentWorkingDirectory) throws IOException {
        return verifyInsideGameDir(resolveAgainstWorkingDirectory(path, currentWorkingDirectory));
    }

    public Path resolveGamePathForCreate(String path, Path currentWorkingDirectory) throws IOException {
        return verifyInsideGameDirForCreate(resolveAgainstWorkingDirectory(path, currentWorkingDirectory));
    }

    public Path resolveNekoWritePath(String path, Path currentWorkingDirectory) throws IOException {
        return verifyInsideNekoRoot(resolveAgainstWorkingDirectory(path, currentWorkingDirectory));
    }

    public Path resolveNekoWritePathForCreate(String path, Path currentWorkingDirectory) throws IOException {
        return verifyInsideNekoRootForCreate(resolveAgainstWorkingDirectory(path, currentWorkingDirectory));
    }


    public boolean isInsideScriptRoot(Path path) {
        Path normalized = canonicalSplicedForm(path);
        return scriptRoots.stream()
                .map(rt -> canonicalSplicedForm(rt.normalize().toAbsolutePath()))
                .anyMatch(normalized::startsWith);
    }

    public boolean isSupportedScriptFile(Path path) {
        return ScriptFilePolicy.legacyRuntime().isSupportedScriptFile(path);
    }

    /* ================= Internal helpers ================= */

    /// Returns the real path if available, otherwise the input path.
    private static Path toRealForm(Path path) {
        try {
            return Files.exists(path) ? path.toRealPath() : path;
        } catch (IOException e) {
            return path;
        }
    }

    private Path resolveAgainstWorkingDirectory(String path, Path currentWorkingDirectory) {
        Path parsed = Path.of(path);
        if (parsed.isAbsolute()) {
            return parsed;
        }
        Path base = currentWorkingDirectory == null ? gameDir : currentWorkingDirectory;
        return base.resolve(parsed);
    }

    private static Path nearestExistingAncestorOrSelf(Path path) {
        Path current = path;
        while (current != null) {
            if (Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
                return current;
            }
            current = current.getParent();
        }
        return null;
    }

    /// Resolve the longest existing prefix with `toRealPath()`, then append any missing
    /// suffix. This normalizes short names, case aliases and symlinks even before creation.
    /// For a dangling symlink, follow its target recursively up to the depth limit.
    /// If resolution fails, fall back to the normalized absolute path.
    private static Path canonicalSplicedForm(Path path) {
        return canonicalSplicedForm(path, 0);
    }

    private static Path canonicalSplicedForm(Path path, int depth) {
        Path abs = path.normalize().toAbsolutePath();
        Path anchor = nearestExistingAncestorOrSelf(abs);
        if (anchor == null) {
            return abs;
        }
        try {
            Path anchorReal = anchor.toRealPath();
            return anchor.getNameCount() == abs.getNameCount()
                    ? anchorReal
                    : anchorReal.resolve(abs.subpath(anchor.getNameCount(), abs.getNameCount()));
        } catch (IOException e) {
            if (depth < 32 && Files.isSymbolicLink(anchor)) {
                try {
                    Path target = Files.readSymbolicLink(anchor);
                    Path resolved = (anchor.getParent() != null ? anchor.getParent().resolve(target) : target)
                            .normalize().toAbsolutePath();
                    Path targetCanonical = canonicalSplicedForm(resolved, depth + 1);
                    return anchor.getNameCount() == abs.getNameCount()
                            ? targetCanonical
                            : targetCanonical.resolve(abs.subpath(anchor.getNameCount(), abs.getNameCount()));
                } catch (IOException ignored) {
                    // Fall through to abs
                }
            }
            return abs;
        }
    }

    /// Reads and creates use the same containment check: the resolved target must stay under
    /// the canonical root. For a final symlink, also check its parent and return the link's
    /// name under that canonical parent rather than the target path.
    private Path verifyInsideRoot(Path path, Path rt) throws IOException {
        Path rootAbs = rt.normalize().toAbsolutePath();
        Path rootForm = canonicalSplicedForm(rootAbs);
        Path normalized = path.normalize().toAbsolutePath();
        if (Files.exists(normalized)) {
            Path realPath = normalized.toRealPath();
            if (!realPath.startsWith(rootForm)) {
                throw new IOException("Symlink escape detected: " + realPath);
            }
            if (Files.isSymbolicLink(normalized)) {
                Path parentReal = normalized.getParent() != null
                        ? canonicalSplicedForm(normalized.getParent())
                        : rootForm;
                if (!parentReal.startsWith(rootForm)) {
                    throw new IOException("Symlink escape detected: " + parentReal);
                }
                return parentReal.resolve(normalized.getFileName());
            }
            return realPath;
        }
        Path spliced = canonicalSplicedForm(normalized);
        if (!spliced.startsWith(rootForm)) {
            if (normalized.startsWith(rootAbs) || normalized.startsWith(rootForm)) {
                // Logically inside the root, but the existing prefix resolves outside it: a symlink
                // ancestor escape
                throw new IOException("Symlink escape detected: " + spliced);
            }
            throw new IOException("Access outside allowed root is forbidden: " + normalized);
        }
        if (Files.isSymbolicLink(normalized)) {
            Path parentReal = normalized.getParent() != null
                    ? canonicalSplicedForm(normalized.getParent())
                    : rootForm;
            if (!parentReal.startsWith(rootForm)) {
                throw new IOException("Symlink escape detected: " + parentReal);
            }
            return parentReal.resolve(normalized.getFileName());
        }
        return spliced;
    }

    private Path verifyInsideRootForCreate(Path path, Path rt) throws IOException {
        return verifyInsideRoot(path, rt);
    }

    private static void ensureDir(Path dir) {
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            NekoJS.LOGGER.error("Failed to create directory: {}", dir, e);
        }
    }
}
