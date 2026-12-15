package com.tkisor.nekojs.api.surface;

/// Physical distribution used for API resolution. [EnvironmentKey#current] maps clients
/// to [#CLIENT] and all other runtimes to [#DEDICATED_SERVER].
public enum RuntimeDist {
    CLIENT,
    DEDICATED_SERVER,
    /// Reserved for an integrated server; not selected by the current mapping.
    INTEGRATED_SERVER
}
