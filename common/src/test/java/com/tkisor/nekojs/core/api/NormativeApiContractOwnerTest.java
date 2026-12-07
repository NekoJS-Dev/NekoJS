package com.tkisor.nekojs.core.api;

import com.tkisor.nekojs.api.data.NbtEntry;
import com.tkisor.nekojs.api.data.PerfTimerValue;
import com.tkisor.nekojs.api.data.TextValue;
import com.tkisor.nekojs.api.facade.IdFacade;
import com.tkisor.nekojs.api.facade.JsonFacade;
import com.tkisor.nekojs.api.facade.ModInfoValue;
import com.tkisor.nekojs.api.facade.NbtFacade;
import com.tkisor.nekojs.api.facade.PerformanceFacade;
import com.tkisor.nekojs.api.facade.PlatformFacade;
import com.tkisor.nekojs.api.facade.RegistryFacade;
import com.tkisor.nekojs.api.facade.RegistryView;
import com.tkisor.nekojs.api.facade.TextFacade;
import com.tkisor.nekojs.api.surface.ApiContribution;
import com.tkisor.nekojs.api.surface.ApiManifest;
import com.tkisor.nekojs.api.surface.ApiRuntimeVersions;
import com.tkisor.nekojs.api.surface.ApiSymbol;
import com.tkisor.nekojs.api.surface.ApiSymbolId;
import com.tkisor.nekojs.platform.IModInfo;
import com.tkisor.nekojs.platform.IPlatform;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertIterableEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Verifies that the core facades, data types, and common event registration classes are the sole
/// reflection input for [CoreManagedApiBootstrap#buildContractSymbols()], frozen surface resolution,
/// and [ApiManifestGenerator].
class NormativeApiContractOwnerTest {

    private static final URI TEST_CODE_SOURCE = URI.create("file:///test-nekojs-owner.jar");

    private static List<ApiSymbol> reflectExpectedInputs() {
        List<ApiSymbol> symbols = new ArrayList<>();
        symbols.addAll(ContractReflector.extractSymbols("ID", IdFacade.class));
        symbols.addAll(ContractReflector.extractSymbols("Platform", PlatformFacade.class));
        symbols.addAll(ContractReflector.extractSymbols("Text", TextFacade.class));
        symbols.addAll(ContractReflector.extractSymbols("JsonIO", JsonFacade.class));
        symbols.addAll(ContractReflector.extractSymbols("NBT", NbtFacade.class));
        symbols.addAll(ContractReflector.extractSymbols("Registry", RegistryFacade.class));
        symbols.addAll(ContractReflector.extractSymbols("Performance", PerformanceFacade.class));
        symbols.addAll(ContractReflector.reflectDataType("TextValue", TextValue.class));
        symbols.addAll(ContractReflector.reflectDataType("RegistryView", RegistryView.class));
        symbols.addAll(ContractReflector.reflectDataType("NbtEntry", NbtEntry.class));
        symbols.addAll(ContractReflector.reflectDataType("ModInfo", ModInfoValue.class));
        symbols.addAll(ContractReflector.reflectDataType("PerfTimer", PerfTimerValue.class));
        symbols.addAll(ContractReflector.reflectEventRegistrationSymbols());
        return symbols;
    }

    @Test
    void contractSymbolsEqualExactReflectionInputUnion() {
        List<ApiSymbol> actual = CoreManagedApiBootstrap.buildContractSymbols();
        List<ApiSymbol> expected = reflectExpectedInputs();

        assertIterableEquals(expected, actual,
                "Core API symbols must match the reflected facade/data-type/event inputs in order");
    }

    @Test
    void highestCallerLoadCarriesTheSameReflectedSymbols() {
        CoreManagedApiBootstrap.CoreManagedApi core = CoreManagedApiBootstrap.load(
                new EmptyPlatform(), TEST_CODE_SOURCE);
        List<ApiSymbol> direct = CoreManagedApiBootstrap.buildContractSymbols();

        assertEquals(direct, core.symbols(),
                "load() must not add, drop, or rewrite symbols relative to buildContractSymbols()");
    }

    @Test
    void resolvedFrozenSurfaceContainsExactlyContractSymbols() {
        CoreManagedApiBootstrap.CoreManagedApi core = CoreManagedApiBootstrap.load(
                new EmptyPlatform(), TEST_CODE_SOURCE);
        FrozenApiRegistry registry = JsApiSurfaceResolver.resolve(
                ApiSurfaceTestSupport.serverEnvironment(), core.symbols(), core.contributions(), List.of());

        Set<String> contractIds = core.symbols().stream().map(s -> s.id().value()).collect(Collectors.toSet());
        Set<String> surfaceIds = registry.environmentSnapshot().surfaceSnapshot().symbols()
                .stream().map(s -> s.id().value()).collect(Collectors.toSet());

        assertEquals(contractIds, surfaceIds,
                "frozen surface must contain exactly the reflected core symbols");
    }

    @Test
    void manifestDerivationConsumesOnlyTheFrozenSurface() {
        CoreManagedApiBootstrap.CoreManagedApi core = CoreManagedApiBootstrap.load(
                new EmptyPlatform(), TEST_CODE_SOURCE);
        FrozenApiRegistry registry = JsApiSurfaceResolver.resolve(
                ApiSurfaceTestSupport.serverEnvironment(), core.symbols(), core.contributions(), List.of());

        ApiRuntimeVersions versions = ApiRuntimeVersionReader.read();
        ApiManifest manifest = ApiManifestGenerator.generate(
                versions, "test", "0.0.0", registry.environmentSnapshot().surfaceSnapshot());

        Set<String> contractIds = core.symbols().stream().map(s -> s.id().value()).collect(Collectors.toSet());
        List<String> manifestIds = manifest.symbols().stream().map(ApiManifest.ManifestSymbol::id).toList();

        assertEquals(contractIds, new HashSet<>(manifestIds),
                "manifest must cover exactly the core symbols");
        assertEquals(manifestIds.size(), new HashSet<>(manifestIds).size(),
                "manifest symbols must not duplicate");
    }

    @Test
    void everyRegisteredContributionReferencesACoreSymbol() {
        CoreManagedApiBootstrap.CoreManagedApi core = CoreManagedApiBootstrap.load(
                new EmptyPlatform(), TEST_CODE_SOURCE);
        Set<String> contractIds = core.symbols().stream().map(s -> s.id().value()).collect(Collectors.toSet());

        List<ApiContribution> contributions = core.contributions().symbolContributions();
        assertTrue(contributions.size() >= 100, "bootstrap should register the core surface");
        for (ApiContribution contribution : contributions) {
            ApiSymbolId id = contribution.symbolId();
            assertTrue(contractIds.contains(id.value()),
                    "contribution references symbol outside core symbols: " + id.value());
        }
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
