package com.tkisor.nekojs.api.capability;

/// Platform capability status. Document platform limits for [#PARTIAL] and
/// report [#UNAVAILABLE] explicitly rather than silently skipping the operation.
public enum CapabilityStatus {
    SUPPORTED,
    PARTIAL,
    UNAVAILABLE
}
