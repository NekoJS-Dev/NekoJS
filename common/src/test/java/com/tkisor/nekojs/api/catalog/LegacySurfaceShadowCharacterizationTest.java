package com.tkisor.nekojs.api.catalog;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.surface.ApiEnvironmentSnapshot;
import com.tkisor.nekojs.api.surface.ApiResolutionException;
import com.tkisor.nekojs.api.surface.ApiSignature;
import com.tkisor.nekojs.api.surface.ApiSymbol;
import com.tkisor.nekojs.api.surface.ApiSymbolId;
import com.tkisor.nekojs.api.surface.ApiTypeRef;
import com.tkisor.nekojs.api.surface.EnvironmentKey;
import com.tkisor.nekojs.api.surface.LegacyGlobalReservation;
import com.tkisor.nekojs.api.surface.LoaderVersion;
import com.tkisor.nekojs.api.surface.RuntimeDist;
import com.tkisor.nekojs.api.surface.ScriptTypeId;
import com.tkisor.nekojs.core.api.CoreManagedApiBootstrap;
import com.tkisor.nekojs.core.api.FrozenApiRegistry;
import com.tkisor.nekojs.core.api.JsApiSurfaceResolver;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import com.tkisor.nekojs.platform.IModInfo;
import com.tkisor.nekojs.platform.IPlatform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/// Characterization of managed global shadowing protection:
///
/// - Legacy bindings in a [NekoScriptCatalogSnapshot] never overwrite or mutate the resolved
///   managed surface symbols;
/// - [JsApiSurfaceResolver] rejects any [LegacyGlobalReservation] that shadows a managed global
///   with `LEGACY_NAME_COLLISION`.
class LegacySurfaceShadowCharacterizationTest {

    private static final URI TEST_CODE_SOURCE = URI.create("file:///test-nekojs-legacy-shadow.jar");
    private static final String MANAGED_NAME = "Text";

    @Test
    void legacyBindingsNeverOverwriteManagedSymbolsInSnapshot() {
        ApiEnvironmentSnapshot managed = managedSnapshot();

        NekoScriptCatalogSnapshot snapshot = new NekoScriptCatalogSnapshot(
                ScriptType.all(),
                List.of(BindingCatalogEntry.of(MANAGED_NAME, ScriptType.SERVER, LegacyApiStub.class, true)),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                List.of(),
                new TypeOutputLayout(Path.of("probe-types"), Path.of("snippets")),
                Map.of(ScriptType.SERVER, managed));

        Set<String> coreIds = CoreManagedApiBootstrap.buildContractSymbols().stream()
                .map(s -> s.id().value()).collect(Collectors.toSet());
        Set<String> managedIds = snapshot.managedApis().get(ScriptType.SERVER).surfaceSnapshot()
                .symbols().stream().map(s -> s.id().value()).collect(Collectors.toSet());
        assertEquals(coreIds, managedIds,
                "legacy catalog entries must not add, remove, or replace managed surface symbols");

        ApiSymbol managedText = symbolById(
                snapshot.managedApis().get(ScriptType.SERVER).surfaceSnapshot().symbols(), "global:" + MANAGED_NAME);
        assertNotNull(managedText);
        ApiSignature managedSig = managedText.signatures().getFirst();
        assertNotEquals(ApiSignature.function(List.of(), ApiTypeRef.voidType()).callKey()
                        + ":" + ApiTypeRef.voidType().compatibilityKey(),
                managedSig.callKey() + ":" + managedSig.returnType().compatibilityKey(),
                "managed global must retain its real reflected signature");
    }

    @Test
    void resolverRejectsLegacyReservationShadowingManagedGlobal() {
        CoreManagedApiBootstrap.CoreManagedApi core =
                CoreManagedApiBootstrap.load(new EmptyPlatform(), TEST_CODE_SOURCE);
        ApiResolutionException thrown = assertThrows(
                ApiResolutionException.class,
                () -> JsApiSurfaceResolver.resolve(
                        environment(), core.symbols(), core.contributions(),
                        List.of(new LegacyGlobalReservation(MANAGED_NAME,
                                ApiSymbolId.parse("global:legacy-" + MANAGED_NAME)))));
        assertEquals("LEGACY_NAME_COLLISION", thrown.code(),
                "legacy shadowing a managed global must fail with LEGACY_NAME_COLLISION");
    }

    private static ApiSymbol symbolById(List<ApiSymbol> symbols, String id) {
        return symbols.stream().filter(s -> s.id().value().equals(id)).findFirst().orElse(null);
    }

    private static ApiEnvironmentSnapshot managedSnapshot() {
        CoreManagedApiBootstrap.CoreManagedApi core =
                CoreManagedApiBootstrap.load(new EmptyPlatform(), TEST_CODE_SOURCE);
        FrozenApiRegistry registry = JsApiSurfaceResolver.resolve(
                environment(), core.symbols(), core.contributions(), List.of());
        return registry.environmentSnapshot();
    }

    private static EnvironmentKey environment() {
        return new EnvironmentKey(
                ScriptTypeId.SERVER,
                RuntimeDist.DEDICATED_SERVER,
                "test",
                "0.0.0",
                LoaderVersion.parse("0.0.0"),
                "1.21.1",
                Map.of());
    }

    public static final class LegacyApiStub {
        public String legacyOnlyMethod() { return "legacy"; }
    }

    private static final class EmptyPlatform implements IPlatform {
        @Override public boolean isClient() { return false; }
        @Override public boolean isDevelopment() { return true; }
        @Override public String getMcVersion() { return "1.21.1"; }
        @Override public Path getGameDir() { return Path.of("."); }
        @Override public Map<String, IModInfo> getMods() { return Map.of(); }
        @Override public IModInfo getInfo(String modID) { return null; }
        @Override public String getLoaderId() { return "test"; }
        @Override public String getLoaderVersion() { return "0.0.0"; }
    }
}
