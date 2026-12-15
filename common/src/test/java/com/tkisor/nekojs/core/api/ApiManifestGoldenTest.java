package com.tkisor.nekojs.core.api;

import com.tkisor.nekojs.api.surface.ApiManifest;
import com.tkisor.nekojs.api.surface.ApiRuntimeVersions;
import com.tkisor.nekojs.api.surface.ApiSurfaceSnapshot;
import com.tkisor.nekojs.api.surface.ApiSymbol;
import com.tkisor.nekojs.api.surface.EnvironmentKey;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Compares the reflected core API with the checked-in manifest at [#GOLDEN_PATH].
class ApiManifestGoldenTest {

    private static final Path GOLDEN_PATH = Path.of("src/test/resources/nekojs/golden/api-manifest-core.json");

    @Test
    void coreApiSurfaceMatchesFrozenGolden() throws Exception {
        ApiManifest manifest = buildManifest();
        String actual = ApiManifestJson.toJson(manifest) + "\n";

        // Gradle passes "false" by default. Only an explicit true may rewrite the baseline.
        if (Boolean.getBoolean("nekojs.golden.regenerate")) {
            Files.createDirectories(GOLDEN_PATH.getParent());
            Files.writeString(GOLDEN_PATH, actual);
            Assumptions.abort("golden regenerated, review the diff before committing");
        }

        String expected = Files.readString(GOLDEN_PATH);
        assertEquals(expected, actual, "API surface drifted from frozen baseline; "
                + "run `./gradlew :common:test -Dnekojs.golden.regenerate=true --tests ...ApiManifestGoldenTest` "
                + "to regenerate, then review the diff (breaking-change review required)");
    }

    @Test
    void manifestCarriesVersionAndPlatformMetadata() {
        ApiManifest manifest = buildManifest();

        // api/spi/runtime versions come from api-runtime.properties (0.0.0 = not gated)
        assertEquals(ApiRuntimeVersionReader.read().apiVersion().toString(), manifest.apiVersion());
        assertEquals("0.0.0", manifest.spiVersion());
        assertEquals(1, manifest.catalogSchemaVersion());
        assertEquals("test", manifest.platform().loader());
        List<String> ids = manifest.symbols().stream().map(ApiManifest.ManifestSymbol::id).toList();
        assertEquals(ids.stream().sorted().toList(), ids, "symbols must be sorted deterministically");
    }

    @Test
    void frozenBaselineCoversCoreFacades() throws Exception {
        ApiManifest manifest = buildManifest();
        List<String> ids = manifest.symbols().stream().map(ApiManifest.ManifestSymbol::id).toList();

        assertTrue(ids.contains("global:Platform"), "Platform global must be frozen: " + ids);
        assertTrue(ids.contains("member:JsonIO.parse"), "JsonIO.parse must be frozen");
        assertTrue(ids.contains("member:Text.of"), "Text.of must be frozen");
        assertTrue(ids.contains("member:NBT.parse"), "NBT.parse must be frozen");
        assertTrue(ids.size() >= 110, "frozen symbol count below baseline: " + ids.size());
    }

    /// Symbol and signature changes must affect the JSON compared in [#coreApiSurfaceMatchesFrozenGolden].
    @Test
    void goldenRejectsRemovedAddedAndChangedSymbols() throws Exception {
        String golden = Files.readString(GOLDEN_PATH);
        ApiManifest manifest = buildManifest();
        List<ApiManifest.ManifestSymbol> symbols = manifest.symbols();
        assertTrue(symbols.size() >= 2, "need at least two symbols to mutate");

        assertNotEquals(golden, json(withSymbols(manifest, symbols.subList(1, symbols.size()))),
                "removing a symbol must change the manifest JSON");

        List<ApiManifest.ManifestSymbol> added = new ArrayList<>(symbols);
        added.add(new ApiManifest.ManifestSymbol("global:zzzNotFrozen", List.of()));
        assertNotEquals(golden, json(withSymbols(manifest, added)),
                "adding a symbol must change the manifest JSON");

        List<ApiManifest.ManifestSymbol> changed = new ArrayList<>(symbols);
        ApiManifest.ManifestSymbol first = changed.get(0);
        List<String> extraSignature = new ArrayList<>(first.signatures());
        extraSignature.add("(java.lang.String)");
        changed.set(0, new ApiManifest.ManifestSymbol(first.id(), extraSignature));
        assertNotEquals(golden, json(withSymbols(manifest, changed)),
                "adding an overload signature must change the manifest JSON");
    }

    @Test
    void regenerateSwitchIsOffForNonTrueValues() {
        assertFalse(Boolean.getBoolean("nekojs.golden.regenerate"),
                "golden regeneration must be off during a normal test run; the gate is a no-op otherwise");
    }

    private static String json(ApiManifest manifest) {
        return ApiManifestJson.toJson(manifest) + "\n";
    }

    private static ApiManifest withSymbols(ApiManifest base, List<ApiManifest.ManifestSymbol> symbols) {
        return new ApiManifest(base.catalogSchemaVersion(), base.apiVersion(), base.spiVersion(),
                base.runtimeContractVersion(), base.nekojsVersion(), base.platform(), symbols);
    }

    private static ApiManifest buildManifest() {
        List<ApiSymbol> symbols = CoreManagedApiBootstrap.buildContractSymbols();
        ApiRuntimeVersions versions = ApiRuntimeVersionReader.read();
        ApiSurfaceSnapshot surface = new ApiSurfaceSnapshot(
                symbols,
                new EnvironmentKey(null, null, null, null, null, null, Map.of()));
        return ApiManifestGenerator.generate(versions, "test", "0.0.0", surface);
    }
}
