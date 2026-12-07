package com.tkisor.nekojs.api.surface;

import java.util.List;
import java.util.Objects;

/// Frozen snapshot of the managed API symbols visible in one [EnvironmentKey].
public record ApiSurfaceSnapshot(
        List<ApiSymbol> symbols,
        EnvironmentKey environmentKey
) {
    public ApiSurfaceSnapshot {
        symbols = List.copyOf(symbols == null ? List.of() : symbols);
        Objects.requireNonNull(environmentKey, "environmentKey");
    }
}
