package com.tkisor.nekojs.core.api;

import com.tkisor.nekojs.api.surface.ApiResolutionException;
import com.tkisor.nekojs.api.surface.ApiRuntimeProvider;
import com.tkisor.nekojs.api.surface.ApiRuntimeView;
import com.tkisor.nekojs.api.surface.ApiSymbol;
import com.tkisor.nekojs.api.surface.EnvironmentKey;
import com.tkisor.nekojs.api.surface.LegacyGlobalReservation;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/// Lazily resolves and caches one [FrozenApiRegistry] per supported [EnvironmentKey].
public final class FrozenApiRegistrySet implements ApiRuntimeProvider {

    private final List<ApiSymbol> coreSymbols;
    private final ApiContributionRegistry contributions;
    private final List<LegacyGlobalReservation> legacyReservations;
    private final List<EnvironmentKey> environmentKeys;
    private final Map<EnvironmentKey, FrozenApiRegistry> cache = new ConcurrentHashMap<>();

    public FrozenApiRegistrySet(
            List<ApiSymbol> coreSymbols,
            ApiContributionRegistry contributions,
            List<LegacyGlobalReservation> legacyReservations,
            List<EnvironmentKey> environmentKeys) {
        this.coreSymbols = List.copyOf(coreSymbols == null ? List.of() : coreSymbols);
        this.contributions = Objects.requireNonNull(contributions, "contributions");
        this.legacyReservations = List.copyOf(
                legacyReservations == null ? List.of() : legacyReservations);
        this.environmentKeys = List.copyOf(
                environmentKeys == null ? List.of() : environmentKeys);
    }

    @Override
    public ApiRuntimeView view(EnvironmentKey key) {
        Objects.requireNonNull(key, "key");
        return registry(key);
    }

    public FrozenApiRegistry registry(EnvironmentKey key) {
        Objects.requireNonNull(key, "key");
        return cache.computeIfAbsent(key, k -> {
            if (!environmentKeys.contains(k)) {
                throw new ApiResolutionException("UNSUPPORTED_ENVIRONMENT",
                        "No environment key found matching " + k,
                        Map.of("environmentKey", k.toString()));
            }
            return JsApiSurfaceResolver.resolve(k, coreSymbols, contributions, legacyReservations);
        });
    }

    public List<EnvironmentKey> environmentKeys() {
        return environmentKeys;
    }

    public List<ApiSymbol> coreSymbols() {
        return coreSymbols;
    }
}
