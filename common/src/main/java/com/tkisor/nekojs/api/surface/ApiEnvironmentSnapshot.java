package com.tkisor.nekojs.api.surface;

import java.util.Objects;

/// Frozen snapshot pairing an [EnvironmentKey] with its resolved [ApiSurfaceSnapshot].
public record ApiEnvironmentSnapshot(
        EnvironmentKey environmentKey,
        ApiSurfaceSnapshot surfaceSnapshot
) {
    public ApiEnvironmentSnapshot {
        Objects.requireNonNull(environmentKey, "environmentKey");
        Objects.requireNonNull(surfaceSnapshot, "surfaceSnapshot");
    }
}
