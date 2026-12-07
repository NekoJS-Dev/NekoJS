package com.tkisor.nekojs.api.surface;

import java.util.List;

/// Serializable observation of the frozen managed API surface (`ApiManifest`).
///
/// Exported by `ApiManifestGenerator` from a frozen [ApiSurfaceSnapshot] and used for API diffs,
/// cross-platform comparison of the core subset, and golden surface regression checks.
///
/// @param catalogSchemaVersion catalog schema version
/// @param apiVersion API version (SemVer string)
/// @param spiVersion SPI version (SemVer string; `0.0.0` = not gated)
/// @param runtimeContractVersion runtime contract version (ESM/CJS, compiler, Node shim)
/// @param nekojsVersion NekoJS version string
/// @param platform platform info (loader + minecraft)
/// @param symbols symbol list (sorted by stable symbol id)
public record ApiManifest(
        int catalogSchemaVersion,
        String apiVersion,
        String spiVersion,
        String runtimeContractVersion,
        String nekojsVersion,
        PlatformInfo platform,
        List<ManifestSymbol> symbols
) {
    public ApiManifest {
        symbols = List.copyOf(symbols == null ? List.of() : symbols);
    }

    /// Platform info.
    public record PlatformInfo(String loader, String minecraft) {}

    /// Manifest record for one symbol: a stable symbol id (such as `global:Platform` or
    /// `member:Platform.getInfo`) plus the call key of each overload (parameter shape only,
    /// without the return type).
    public record ManifestSymbol(String id, List<String> signatures) {
        public ManifestSymbol {
            signatures = List.copyOf(signatures == null ? List.of() : signatures);
        }
    }
}
