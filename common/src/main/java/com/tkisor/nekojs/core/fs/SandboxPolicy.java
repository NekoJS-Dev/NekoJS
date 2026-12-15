package com.tkisor.nekojs.core.fs;

import com.tkisor.nekojs.core.config.SandboxConfig;

import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.Path;

/// Restricts script writes and deletions to the NekoJS root, or to the game directory
/// when `allowFsWriteOutsideNekojs` is enabled. Both modes protect `nekojs/config/`
/// and the legacy `config/nekojs-engine.toml` file.
///
/// This policy covers the Graal and Node script filesystems, not host configuration writes.
public final class SandboxPolicy {

    private final NekoJSPaths paths;
    private final boolean allowWriteOutsideNekojs;
    private final Path protectedConfigDir;
    private final Path protectedLegacyEngineConfig;

    public SandboxPolicy(SandboxConfig config, NekoJSPaths paths) {
        this.paths = paths;
        this.allowWriteOutsideNekojs = config.allowFsWriteOutsideNekojs();
        this.protectedConfigDir = NekoJSPaths.canonicalForm(paths.config());
        this.protectedLegacyEngineConfig = NekoJSPaths.canonicalForm(paths.legacyEngineConfig());
    }

    /**
     * Decides a write target (create or overwrite). Used by the Graal FileSystem layer, where the
     * path is already a resolved absolute path.
     *
     * @throws AccessDeniedException the path leaves the writable scope, or hits the protected
     *                               engine config
     */
    public Path resolveWrite(Path path) throws IOException {
        Path target = allowWriteOutsideNekojs
                ? paths.verifyInsideGameDirForCreate(path)
                : paths.verifyInsideNekoRootForCreate(path);
        return rejectProtected(target);
    }

    /** Decides a delete or rename target (existing-path variant). */
    public Path resolveWriteExisting(Path path) throws IOException {
        Path target = allowWriteOutsideNekojs
                ? paths.verifyInsideGameDir(path)
                : paths.verifyInsideNekoRoot(path);
        return rejectProtected(target);
    }

    /**
     * Decides a write target for the Node shim layer: a raw string, resolved against the current
     * working directory.
     */
    public Path resolveWrite(String path, Path currentWorkingDirectory) throws IOException {
        Path target = allowWriteOutsideNekojs
                ? paths.resolveGamePathForCreate(path, currentWorkingDirectory)
                : paths.resolveNekoWritePathForCreate(path, currentWorkingDirectory);
        return rejectProtected(target);
    }

    /** Decides a delete or rename target for the Node shim layer (existing-path variant). */
    public Path resolveWriteExisting(String path, Path currentWorkingDirectory) throws IOException {
        Path target = allowWriteOutsideNekojs
                ? paths.resolveGamePath(path, currentWorkingDirectory)
                : paths.resolveNekoWritePath(path, currentWorkingDirectory);
        return rejectProtected(target);
    }

    /**
     * Whether the path is a file that defines the sandbox itself: the nekojs/config/ directory or
     * the single legacy engine config file.
     */
    public boolean isProtectedConfigPath(Path path) {
        Path canonical = NekoJSPaths.canonicalForm(path);
        return canonical.startsWith(protectedConfigDir) || canonical.equals(protectedLegacyEngineConfig);
    }

    private Path rejectProtected(Path target) throws AccessDeniedException {
        if (isProtectedConfigPath(target)) {
            throw new AccessDeniedException(target.toString(), null,
                    "engine configuration files cannot be modified from scripts (they define the sandbox itself)");
        }
        return target;
    }
}
