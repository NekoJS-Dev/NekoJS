//? if fabric {
/*package com.tkisor.nekojs.fabric.resource;

import com.tkisor.nekojs.TestGameDirs;
import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.event.DispatchEventBus;
import com.tkisor.nekojs.api.event.EventGroupRegistry;
import com.tkisor.nekojs.api.event.EventListenerToken;
import com.tkisor.nekojs.bindings.event.ServerEvents;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.pack.ScriptPack;
import com.tkisor.nekojs.core.pack.ScriptPackManifest;
import com.tkisor.nekojs.core.pack.ScriptPackScope;
import com.tkisor.nekojs.fabric.FabricCorePlugin;
import com.tkisor.nekojs.fabric.client.FabricClientResourceReload;
import com.tkisor.nekojs.fabric.event.FabricClientEventBindings;
import com.tkisor.nekojs.fabric.event.FabricServerEventBindings;
import com.tkisor.nekojs.platform.IModInfo;
import com.tkisor.nekojs.platform.IPlatform;
import com.tkisor.nekojs.platform.Platform;
import com.tkisor.nekojs.wrapper.DataGenerationBatch;
import com.tkisor.nekojs.wrapper.DataGeneratorJS;
import com.tkisor.nekojs.wrapper.LangGeneratorJS;
import net.minecraft.SharedConstants;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Verifies Fabric server `generateData` and client `generateAssets`/`lang` + F3+T reload wiring,
/// same-reload pack visibility, re-entrancy guards, and dedicated-server client-class isolation.
class FabricResourceGenerationLifecycleTest {

    @BeforeAll
    static void setupPlatform() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        try {
            Platform.init(new IPlatform() {
                @Override public boolean isClient() { return false; }
                @Override public boolean isDevelopment() { return true; }
                @Override public String getMcVersion() { return "26.1.2"; }
                @Override public Path getGameDir() {
                    return TestGameDirs.unique("nekojs-fabric-resource-gen");
                }
                @Override public Map<String, IModInfo> getMods() { return Map.of(); }
                @Override public IModInfo getInfo(String modID) { return null; }
                @Override public String getLoaderId() { return "fabric"; }
                @Override public String getLoaderVersion() { return "0"; }
            });
        } catch (IllegalStateException ignored) {
            // Reuse already-initialized Platform in shared test JVM.
        }
    }

    @Test
    void fabricCorePluginExposesGenerateDataGenerateAssetsAndLangBuses() {
        EventGroupRegistry registry = new EventGroupRegistry.Impl().scopedTo("nekojs");
        FabricCorePlugin plugin = new FabricCorePlugin();
        plugin.registerEvents(registry);
        plugin.registerClientEvents(registry);

        assertEquals("generateData", ServerEvents.GENERATE_DATA.eventName());
        assertEquals(ScriptType.SERVER, ServerEvents.GENERATE_DATA.scriptType());
        assertEquals("generateAssets", FabricClientEventBindings.GENERATE_ASSETS.eventName());
        assertEquals(ScriptType.CLIENT, FabricClientEventBindings.GENERATE_ASSETS.scriptType());
        assertEquals("lang", FabricClientEventBindings.LANG.eventName());
        assertEquals(ScriptType.CLIENT, FabricClientEventBindings.LANG.scriptType());

        assertTrue(registry.view().get("nekojs:ServerEvents").viewBuses().containsKey("generateData"),
                "Fabric ServerEvents group must expose generateData");
        assertTrue(registry.view().get("nekojs:ServerEvents").viewBuses().containsKey("lootTables"),
                "Fabric ServerEvents group must expose lootTables");
        assertTrue(registry.view().get("nekojs:ClientEvents").viewBuses().containsKey("generateAssets"),
                "Fabric ClientEvents group must expose generateAssets");
        assertTrue(registry.view().get("nekojs:ClientEvents").viewBuses().containsKey("lang"),
                "Fabric ClientEvents group must expose lang");
    }

    @Test
    void lootTablesListenerRunsBeforeGenerateDataAndTriggersReloadOnce() throws Exception {
        Path dataRoot = NekoJSPaths.get().root().resolve("fabric_loot_tables_refresh_test_data");
        deleteIfExists(dataRoot);
        List<String> order = new ArrayList<>();
        AtomicInteger reloads = new AtomicInteger();

        var lootToken = ServerEvents.LOOT_TABLES.bus().listen(event -> {
            order.add("lootTables");
            event.setJson("nekojs:fabric_test_table", "{\"type\":\"minecraft:chest\",\"pools\":[]}");
        });
        @SuppressWarnings("unchecked")
        DispatchEventBus<DataGeneratorJS, String> genBus =
                (DispatchEventBus<DataGeneratorJS, String>) ServerEvents.GENERATE_DATA.bus();
        var genToken = genBus.listen("after_mods", gen -> order.add("generateData"));
        try {
            FabricServerEventBindings.refreshGeneratedData(dataRoot, () -> {
                reloads.incrementAndGet();
                FabricServerEventBindings.onStartDataPackReload(dataRoot);
            });
            assertEquals(List.of("lootTables", "generateData"), order,
                    "lootTables must run before generateData without double-firing on nested reload");
            assertEquals(1, reloads.get(),
                    "Active lootTables listener must trigger a datapack reload so REPLACE applies edits");
        } finally {
            ServerEvents.LOOT_TABLES.bus().unregister(lootToken);
            genBus.unregister(genToken);
            com.tkisor.nekojs.wrapper.event.server.LootTableEventJS.clearPending();
            deleteIfExists(dataRoot);
        }
    }

    @Test
    void lootTablesClearsPreviousPendingBatchAcrossReloadsAndInjectsCreatedTables() {
        var firstId = Identifier.parse("nekojs:fabric_created_round_1");
        var secondId = Identifier.parse("nekojs:fabric_created_round_2");
        var removedId = Identifier.parse("minecraft:chests/simple_dungeon");

        var round1Token = ServerEvents.LOOT_TABLES.bus().listen(event -> {
            event.create(firstId.toString(), "{\"type\":\"minecraft:chest\",\"pools\":[]}");
            event.remove(removedId.toString());
        });
        try {
            assertTrue(FabricServerEventBindings.postLootTables());
            Map<Identifier, net.minecraft.world.level.storage.loot.LootTable> elements = new java.util.HashMap<>();
            int injected = com.tkisor.nekojs.wrapper.event.server.LootTableEventJS.injectPendingCreatedTables(
                    elements, com.mojang.serialization.JsonOps.INSTANCE);
            assertEquals(1, injected, "create() must inject missing loot table into scanned map");
            assertTrue(elements.containsKey(firstId), "Created loot table must be present in reloaded table map");
        } finally {
            ServerEvents.LOOT_TABLES.bus().unregister(round1Token);
        }

        var round2Token = ServerEvents.LOOT_TABLES.bus().listen(event ->
                event.create(secondId.toString(), "{\"type\":\"minecraft:chest\",\"pools\":[]}"));
        try {
            assertTrue(FabricServerEventBindings.postLootTables());
            var probe = new com.tkisor.nekojs.wrapper.event.server.LootTableEventJS();
            assertEquals(null, probe.getJson(firstId.toString()),
                    "Previous reload's pending setJson/create must be cleared before the next LOOT_TABLES dispatch");
            assertNotNull(probe.getJson(secondId.toString()),
                    "Current reload's created table must be pending");
            assertEquals(null,
                    com.tkisor.nekojs.wrapper.event.server.LootTableEventJS.applyPendingReplacement(
                            removedId, net.minecraft.world.level.storage.loot.LootTable.EMPTY, null),
                    "Previous reload's pending remove must be cleared before the next LOOT_TABLES dispatch");
        } finally {
            ServerEvents.LOOT_TABLES.bus().unregister(round2Token);
        }

        // Removing all listeners must clear the remaining pending batch once and then settle to no-op.
        assertTrue(FabricServerEventBindings.postLootTables(),
                "Clearing leftover pending state after removing listeners must still request one reload");
        assertFalse(com.tkisor.nekojs.wrapper.event.server.LootTableEventJS.hasPending());
        assertFalse(FabricServerEventBindings.postLootTables(),
                "Subsequent reload with no listeners and no pending state must return false");
    }

    @Test
    void generatedServerDataIsImmediatelyVisibleInSameReloadEvenWhenDataDirStartsMissing() throws Exception {
        Path dataRoot = NekoJSPaths.get().data();
        Path nsDir = dataRoot.resolve("fabric_gen_test");
        deleteIfExists(nsDir);

        // First discover the pack via FabricDirectoryPackSource.loadPacks BEFORE generateData publishes.
        var source = new FabricDirectoryPackSource(PackType.SERVER_DATA, null);
        List<Pack> discovered = new ArrayList<>();
        source.loadPacks(discovered::add);
        assertEquals(1, discovered.size(), "FabricDirectoryPackSource must expose the directory pack");
        assertTrue(Files.isDirectory(dataRoot), "loadPacks must ensure the generated data directory exists");

        AtomicInteger round = new AtomicInteger(1);
        @SuppressWarnings("unchecked")
        DispatchEventBus<DataGeneratorJS, String> bus =
                (DispatchEventBus<DataGeneratorJS, String>) ServerEvents.GENERATE_DATA.bus();
        EventListenerToken<DataGeneratorJS> token = bus.listen("after_mods", gen -> {
            int current = round.get();
            gen.json("fabric_gen_test/advancement/round_" + current + ".json",
                    "{\"criteria\":{},\"round\":" + current + "}");
        });
        try {
            // Round 1: simulate START_DATA_PACK_RELOAD publishing before Pack.open() / MultiPackResourceManager.
            DataGenerationBatch.PublishResult first = FabricServerEventBindings.postGenerateData();
            assertNotNull(first, "First generateData batch must succeed");
            assertTrue(first.published().contains("fabric_gen_test/advancement/round_1.json"));

            List<PackResources> expanded1 = FabricDirectoryPackResources.expand(openPack(discovered.getFirst()));
            try (var manager = new MultiPackResourceManager(PackType.SERVER_DATA, expanded1)) {
                var resource = manager.getResource(Identifier.parse("fabric_gen_test:advancement/round_1.json"));
                assertTrue(resource.isPresent(), "Round 1 generated file must be visible in the same reload");
                try (var in = resource.get().open()) {
                    assertTrue(new String(in.readAllBytes(), StandardCharsets.UTF_8).contains("\"round\":1"));
                }
            }

            // Round 2: publish another file without re-running loadPacks; Pack.open() must pick it up immediately.
            round.set(2);
            DataGenerationBatch.PublishResult second = FabricServerEventBindings.postGenerateData();
            assertNotNull(second, "Second generateData batch must succeed");
            assertTrue(second.published().contains("fabric_gen_test/advancement/round_2.json"));

            List<PackResources> expanded2 = FabricDirectoryPackResources.expand(openPack(discovered.getFirst()));
            try (var manager = new MultiPackResourceManager(PackType.SERVER_DATA, expanded2)) {
                assertTrue(manager.getResource(Identifier.parse("fabric_gen_test:advancement/round_2.json")).isPresent(),
                        "Round 2 generated file must be visible in the same reload without re-discovering packs");
            }
        } finally {
            bus.unregister(token);
            deleteIfExists(nsDir);
        }
    }

    @Test
    void refreshGeneratedDataReloadsPacksOnceAndSuppressesDuplicateStartDataPackReload() throws Exception {
        Path dataRoot = NekoJSPaths.get().root().resolve("fabric_refresh_gen_test_data");
        deleteIfExists(dataRoot);
        deleteIfExists(NekoJSPaths.get().root().resolve(DataGenerationBatch.STATE_DIR_NAME));

        AtomicInteger generateCalls = new AtomicInteger();
        AtomicInteger reloadTriggers = new AtomicInteger();
        @SuppressWarnings("unchecked")
        DispatchEventBus<DataGeneratorJS, String> bus =
                (DispatchEventBus<DataGeneratorJS, String>) ServerEvents.GENERATE_DATA.bus();
        EventListenerToken<DataGeneratorJS> token = bus.listen("after_mods", gen -> {
            int call = generateCalls.incrementAndGet();
            gen.json("fabric_refresh_test/advancement/pass_" + call + ".json",
                    "{\"criteria\":{},\"pass\":" + call + "}");
        });
        try {
            // Simulates initial SERVER_STARTED or /nekojs reload server triggering server.reloadResources
            // (which synchronously fires START_DATA_PACK_RELOAD at HEAD).
            DataGenerationBatch.PublishResult refreshed = FabricServerEventBindings.refreshGeneratedData(dataRoot, () -> {
                reloadTriggers.incrementAndGet();
                FabricServerEventBindings.onStartDataPackReload(dataRoot);
            });
            assertNotNull(refreshed, "refreshGeneratedData must return publish result");
            assertEquals(1, generateCalls.get(),
                    "Nested START_DATA_PACK_RELOAD during programmatic refresh must not double-fire generateData");
            assertEquals(1, reloadTriggers.get(),
                    "Published files must trigger one datapack reload so newly generated data takes effect");
            assertTrue(Files.isRegularFile(dataRoot.resolve("fabric_refresh_test/advancement/pass_1.json")),
                    "Published generated data file must exist in dataRoot");

            // A subsequent vanilla /reload must still run generateData normally once suppression clears.
            DataGenerationBatch.PublishResult vanillaReload = FabricServerEventBindings.onStartDataPackReload(dataRoot);
            assertNotNull(vanillaReload, "Subsequent START_DATA_PACK_RELOAD must resume normal generation");
            assertEquals(2, generateCalls.get(),
                    "Vanilla /reload after programmatic refresh must invoke generateData again");
        } finally {
            bus.unregister(token);
            deleteIfExists(dataRoot);
        }
    }

    @Test
    void refreshGeneratedDataSkipsReloadWhenNothingPublishedAndWiresBootAndCommandPaths() throws Exception {
        Path dataRoot = NekoJSPaths.get().root().resolve("fabric_empty_refresh_test_data");
        deleteIfExists(dataRoot);

        AtomicInteger reloadTriggers = new AtomicInteger();
        try {
            DataGenerationBatch.PublishResult empty =
                    FabricServerEventBindings.refreshGeneratedData(dataRoot, reloadTriggers::incrementAndGet);
            assertNotNull(empty, "Empty generateData batch must still succeed");
            assertTrue(empty.published().isEmpty(), "No files should be published when no listeners emit data");
            assertEquals(0, reloadTriggers.get(),
                    "Empty generateData batch must not trigger an unnecessary datapack reload");
        } finally {
            deleteIfExists(dataRoot);
        }

        Path repoRoot = locateRepoRoot();
        String bindings = Files.readString(
                repoRoot.resolve("src/fabric/java/com/tkisor/nekojs/fabric/event/FabricServerEventBindings.java"),
                StandardCharsets.UTF_8);
        String fabricCommands = Files.readString(
                repoRoot.resolve("src/fabric/java/com/tkisor/nekojs/fabric/FabricNekoJSCommands.java"),
                StandardCharsets.UTF_8);
        String commandSupport = Files.readString(
                repoRoot.resolve("src/main/java/com/tkisor/nekojs/command/NekoJSCommandSupport.java"),
                StandardCharsets.UTF_8);

        assertTrue(bindings.contains("refreshGeneratedData(server);"),
                "Fabric SERVER_STARTED must refresh initial generated server data");
        assertTrue(bindings.contains("onStartDataPackReload()"),
                "Fabric START_DATA_PACK_RELOAD must route through suppression-aware onStartDataPackReload()");
        assertTrue(fabricCommands.contains("FabricServerEventBindings::refreshGeneratedData"),
                "Fabric command registration must wire post-reload generateData refresh");
        assertTrue(commandSupport.contains("if (!dataPacksReloaded)")
                        && commandSupport.contains("postServerReload.accept(server);"),
                "Shared command support must run postServerReload only when ScriptPackDataManager did not reload");
    }

    @Test
    @SuppressWarnings("unchecked")
    void scriptOnlyRefreshRequiresNoLayersOrGenerators(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("manifest.json"), "{\"id\":\"plain\"}");
        var packs = List.of(new ScriptPack("plain", "plain", "1", ScriptPackScope.SERVER_CACHE, root,
                true, ScriptPackManifest.load(root, "plain")));
        var plugins = List.<NekoJSPlugin>of(new NekoJSPlugin() {});
        assertTrue(FabricClientPackResources.noClientResources(packs, plugins));
        var assets = (DispatchEventBus<DataGeneratorJS, String>) FabricClientEventBindings.GENERATE_ASSETS.bus();
        var languages = (DispatchEventBus<LangGeneratorJS, String>) FabricClientEventBindings.LANG.bus();
        var asset = assets.listen("after_mods", gen -> {});
        try {
            assertFalse(FabricClientPackResources.noClientResources(packs, plugins));
        } finally {
            assets.unregister(asset);
        }
        var lang = languages.listen("en_us", gen -> {});
        try {
            assertFalse(FabricClientPackResources.noClientResources(packs, plugins));
        } finally {
            languages.unregister(lang);
        }
        assertTrue(FabricClientPackResources.noClientResources(packs, plugins));
        Files.createDirectories(root.resolve("assets"));
        assertFalse(FabricClientPackResources.noClientResources(packs, plugins));
    }

    @Test
    void pluginGenerationCannotBeInferredFromThePackContents() {
        class Producer implements NekoJSPlugin {
            @Override public void generateAssets(DataGeneratorJS gen) {}
        }
        assertFalse(FabricClientPackResources.noClientResources(List.of(), List.of(new Producer() {})));
        assertFalse(FabricClientPackResources.noClientResources(List.of(), List.of(new NekoJSPlugin() {
            @Override public void generateLang(LangGeneratorJS gen) {}
        })));
        assertFalse(FabricClientPackResources.noClientResources(List.of(), List.of(new NekoJSPlugin() {
            @Override public java.util.Set<String> generatedLangs() { return java.util.Set.of(); }
        })));
    }

    @Test
    void failedInitialGenerationStillConsumesTheFirstAttempt() {
        AtomicInteger reloads = new AtomicInteger();
        List<String> errors = new ArrayList<>();
        var coordinator = new FabricClientResourceReload(
                () -> { throw new IllegalStateException("asset fixture"); },
                reloads::incrementAndGet, (phase, error) -> errors.add(phase));
        coordinator.markInitialScriptsLoaded();
        coordinator.onOpenFull();
        assertEquals(0, reloads.get());
        coordinator.onOpenFull();
        assertEquals(1, reloads.get());
        assertEquals(List.of("generate_assets", "generate_assets"), errors);
    }

    @Test
    void clientReloadLifecycleHandlesInitialBootF3TReloadSuppressedRefreshAndReentrancy() throws Exception {
        Path assetsRoot = NekoJSPaths.get().assets().resolve("fabric_client_reload_test");
        deleteIfExists(assetsRoot);

        AtomicInteger scriptReloads = new AtomicInteger();
        AtomicInteger assetGenerations = new AtomicInteger();
        List<String> errors = new ArrayList<>();
        AtomicReference<FabricClientResourceReload> coordinatorRef = new AtomicReference<>();

        var coordinator = new FabricClientResourceReload(
                () -> assetsRoot,
                scriptReloads::incrementAndGet,
                (phase, err) -> errors.add(phase + ":" + err.getMessage()));
        coordinatorRef.set(coordinator);

        @SuppressWarnings("unchecked")
        DispatchEventBus<DataGeneratorJS, String> assetsBus =
                (DispatchEventBus<DataGeneratorJS, String>) FabricClientEventBindings.GENERATE_ASSETS.bus();
        @SuppressWarnings("unchecked")
        DispatchEventBus<LangGeneratorJS, String> langBus =
                (DispatchEventBus<LangGeneratorJS, String>) FabricClientEventBindings.LANG.bus();

        EventListenerToken<DataGeneratorJS> assetsToken = assetsBus.listen("after_mods", gen -> {
            int count = assetGenerations.incrementAndGet();
            gen.json("demo/models/item/sample.json", "{\"parent\":\"minecraft:item/generated\",\"pass\":" + count + "}");
            // Attempt a re-entrant openFull invocation from inside generateAssets; must be ignored.
            coordinatorRef.get().onOpenFull();
        });
        EventListenerToken<LangGeneratorJS> langToken = langBus.listen("en_us", lang ->
                lang.add("item.demo.sample", "Sample " + assetGenerations.get()));

        try {
            // Before initial CLIENT scripts finish loading, openFull must do nothing.
            coordinator.onOpenFull();
            assertEquals(0, scriptReloads.get(), "Premature openFull must not reload CLIENT scripts");
            assertEquals(0, assetGenerations.get(), "Premature openFull must not generate assets");

            // Initial startup: scripts loaded before Options, then first openFull runs generation without redundant reload.
            coordinator.markInitialScriptsLoaded();
            coordinator.onOpenFull();
            assertEquals(0, scriptReloads.get(), "First openFull after initial script load must not redundantly reload");
            assertEquals(1, assetGenerations.get(), "First openFull must run initial asset generation once (re-entrancy blocked)");
            assertTrue(Files.isRegularFile(assetsRoot.resolve("demo/models/item/sample.json")));
            assertTrue(Files.isRegularFile(assetsRoot.resolve("lang/en_us.json")));
            assertTrue(Files.readString(assetsRoot.resolve("lang/en_us.json")).contains("Sample 1"));

            // Explicit F3+T reload: must reload CLIENT scripts and regenerate assets/lang.
            coordinator.onOpenFull();
            assertEquals(1, scriptReloads.get(), "F3+T openFull must trigger CLIENT script reload");
            assertEquals(2, assetGenerations.get(), "F3+T openFull must regenerate assets");
            assertTrue(Files.readString(assetsRoot.resolve("lang/en_us.json")).contains("Sample 2"));

            // World-pack / remote-pack programmatic reload: skips redundant script reload but still regenerates assets/lang.
            coordinator.runWithoutScriptReload(() -> {
                coordinator.runWithoutScriptReload(coordinator::onOpenFull);
                coordinator.onOpenFull();
            });
            assertEquals(1, scriptReloads.get(), "Nested refresh must not end outer suppression");
            assertEquals(4, assetGenerations.get(), "Suppressed refreshes must still regenerate assets/lang");
            assertTrue(Files.readString(assetsRoot.resolve("lang/en_us.json")).contains("Sample 4"));
            coordinator.onOpenFull();
            assertEquals(2, scriptReloads.get(), "Script reloads resume after the outer scope exits");
            assertEquals(5, assetGenerations.get());

            assertTrue(errors.isEmpty(), "Expected zero recorded errors, got: " + errors);
        } finally {
            assetsBus.unregister(assetsToken);
            langBus.unregister(langToken);
            deleteIfExists(assetsRoot);
        }
    }

    @Test
    void dedicatedServerPackSourceNeverReferencesClientClassesOrInvokesClientHook() throws Exception {
        // 1. Source-level isolation: FabricDirectoryPackSource must stay free of client imports and McClientCompat.
        Path repoRoot = locateRepoRoot();
        String packSourceCode = Files.readString(
                repoRoot.resolve("src/fabric/java/com/tkisor/nekojs/fabric/resource/FabricDirectoryPackSource.java"),
                StandardCharsets.UTF_8);
        assertFalse(packSourceCode.contains("net.minecraft.client."),
                "FabricDirectoryPackSource must never statically reference net.minecraft.client.*");
        assertFalse(packSourceCode.contains("McClientCompat"),
                "FabricDirectoryPackSource must never reference McClientCompat");

        // 2. Runtime isolation: opening PackType.SERVER_DATA must never invoke the client openFull hook.
        AtomicInteger clientHookCalls = new AtomicInteger();
        FabricDirectoryPackSource.setClientOpenFullHook(clientHookCalls::incrementAndGet);
        try {
            var serverSource = new FabricDirectoryPackSource(PackType.SERVER_DATA, null);
            List<Pack> packs = new ArrayList<>();
            serverSource.loadPacks(packs::add);
            assertEquals(1, packs.size());
            List<PackResources> opened = openPack(packs.getFirst());
            assertFalse(opened.isEmpty());
            for (PackResources resource : opened) {
                resource.close();
            }
            assertEquals(0, clientHookCalls.get(), "SERVER_DATA openFull must never invoke clientOpenFullHook");
        } finally {
            FabricDirectoryPackSource.setClientOpenFullHook(null);
        }
    }

    private static List<PackResources> openPack(Pack pack) {
        //? if >=26.3 {
        //return pack.open().toList();
        //?} else {
        return List.of(pack.open());
        //?}
    }

    private static Path locateRepoRoot() {
        Path dir = Path.of("").toAbsolutePath();
        while (dir != null) {
            if (Files.isRegularFile(dir.resolve("stonecutter.gradle.kts"))
                    && Files.isDirectory(dir.resolve("src"))) {
                return dir;
            }
            dir = dir.getParent();
        }
        throw new IllegalStateException("Cannot locate repo root from " + Path.of("").toAbsolutePath());
    }

    private static void deleteIfExists(Path path) throws Exception {
        if (!Files.exists(path)) return;
        try (var stream = Files.walk(path)) {
            stream.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (Exception ignored) {
                }
            });
        }
    }
}
*///?}
