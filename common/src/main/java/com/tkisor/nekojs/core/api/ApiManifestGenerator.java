package com.tkisor.nekojs.core.api;

import com.tkisor.nekojs.api.surface.ApiManifest;
import com.tkisor.nekojs.api.surface.ApiManifest.PlatformInfo;
import com.tkisor.nekojs.api.surface.ApiRuntimeVersions;
import com.tkisor.nekojs.api.surface.ApiSignature;
import com.tkisor.nekojs.api.surface.ApiSurfaceSnapshot;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/// Builds an [ApiManifest] from a runtime version snapshot and a frozen [ApiSurfaceSnapshot].
///
/// Every list is sorted for determinism so separate JVM runs produce identical output:
/// symbols by stable id, and each symbol's signatures by call key.
public final class ApiManifestGenerator {

    private ApiManifestGenerator() {}

    /// Generates an [ApiManifest] for the given runtime versions, platform metadata, and frozen surface.
    ///
    /// @param versions runtime version snapshot
    /// @param loader platform loader id, such as `neoforge` or `fabric`
    /// @param minecraft Minecraft version id, such as `26.1` or `1.21.1`
    /// @param surface frozen API surface snapshot
    public static ApiManifest generate(
            ApiRuntimeVersions versions,
            String loader,
            String minecraft,
            ApiSurfaceSnapshot surface) {
        Objects.requireNonNull(versions, "versions");
        Objects.requireNonNull(loader, "loader");
        Objects.requireNonNull(minecraft, "minecraft");
        Objects.requireNonNull(surface, "surface");

        List<ApiManifest.ManifestSymbol> symbols = surface.symbols().stream()
                .map(symbol -> new ApiManifest.ManifestSymbol(
                        symbol.id().value(),
                        symbol.signatures().stream()
                                .map(ApiSignature::callKey)
                                .sorted()
                                .toList()))
                .sorted(Comparator.comparing(ApiManifest.ManifestSymbol::id))
                .toList();

        return new ApiManifest(
                versions.catalogSchemaVersion(),
                versions.apiVersion().toString(),
                versions.spiVersion().toString(),
                versions.runtimeContractVersion().toString(),
                versions.nekojsVersion(),
                new PlatformInfo(loader, minecraft),
                symbols);
    }
}
