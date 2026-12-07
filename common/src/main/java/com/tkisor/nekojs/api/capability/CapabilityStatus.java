package com.tkisor.nekojs.api.capability;

/// Three-state availability classification for a platform capability.
///
/// - [#SUPPORTED]: the capability is fully available on the target platform;
/// - [#PARTIAL]: the capability is partially available with platform-specific limitations;
/// - [#UNAVAILABLE]: the capability is not available and must be reported explicitly rather than silently no-op'd.
public enum CapabilityStatus {
    SUPPORTED,
    PARTIAL,
    UNAVAILABLE
}
