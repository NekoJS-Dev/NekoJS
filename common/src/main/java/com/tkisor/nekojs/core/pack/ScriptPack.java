package com.tkisor.nekojs.core.pack;

import com.tkisor.nekojs.api.ScriptType;

import java.nio.file.Path;

/**
 * A scanned script pack: manifest metadata, scope and enabled state (the state file wins over the
 * manifest default). Script directories in the pack are {@code <root>/<type.name>_scripts/}, the
 * same naming rule as flat script directories.
 */
public record ScriptPack(
    String id,
    String name,
    String version,
    ScriptPackScope scope,
    Path root,
    boolean enabled,
    ScriptPackManifest manifest
) {

    /// A transport directory names the original scope even for a legacy manifest.
    /// Unqualified cache directories retain their original selector and script IDs.
    ScriptPackScope origin() {
        if (scope == ScriptPackScope.SERVER_CACHE) {
            String directory = root.getFileName().toString();
            if (directory.equals(ScriptPackScope.WORLD.idSegment() + "_" + id)) return ScriptPackScope.WORLD;
            if (directory.equals(ScriptPackScope.GLOBAL.idSegment() + "_" + id)) return ScriptPackScope.GLOBAL;
        }
        return scope;
    }

    /// Source-qualified selector for management, independent of runtime activation.
    public String selector() {
        ScriptPackScope origin = origin();
        return scope.name() + ":" + (origin == scope ? "" : origin.idSegment() + ":") + id;
    }

    /** Script directory of this pack for one script type. It may not exist, so callers check first. */
    public Path scriptsDirFor(ScriptType type) {
        return root.resolve(type.scriptsDirectoryName());
    }

    /// Relative script path prefix, for example `worldpacks/demo/`.
    public String idPathPrefix() {
        if (scope == ScriptPackScope.SERVER_CACHE && (manifest.descriptor() != null || origin() != scope)) {
            return scope.idSegment() + "/" + root.getFileName() + "/";
        }
        return scope.idSegment() + "/" + id + "/";
    }

    /// Full prefix used to unregister a pack's listeners for one script type,
    /// for example `nekojs:server/worldpacks/demo/`.
    public String scriptIdPrefix(ScriptType type) {
        return "nekojs:" + type.name + "/" + idPathPrefix();
    }

    @Override
    public String toString() {
        return scope + ":" + id + "@" + root;
    }
}
