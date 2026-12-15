package com.tkisor.nekojs.core.pack;

/// Determines where a script pack comes from and when it is active.
///
/// - `GLOBAL` packs follow the normal script lifecycle, independent of the save.
/// - `WORLD` packs load at server startup and unload when the server stops.
/// - `SERVER_CACHE` packs require verification and trust. Once admitted, they ignore local
///   and manifest enablement settings. Disconnecting unloads them but retains files for reuse by hash.
/// - `MOD` packs come from loaded mods and use the manifest's enablement default.
public enum ScriptPackScope {
    GLOBAL("packs"),
    WORLD("worldpacks"),
    SERVER_CACHE("serverpacks"),
    MOD("modpacks");

    /** Prefix segment in the ScriptId path; see {@link ScriptPack#idPathPrefix()}. */
    private final String idSegment;

    ScriptPackScope(String idSegment) {
        this.idSegment = idSegment;
    }

    public String idSegment() {
        return idSegment;
    }
}
