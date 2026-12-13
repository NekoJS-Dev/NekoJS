package com.tkisor.nekojs.bindings.event;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

import static com.tkisor.nekojs.SourceTrace.ROOT;
import static com.tkisor.nekojs.SourceTrace.code;
import static com.tkisor.nekojs.SourceTrace.count;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Checks platform event wiring, logical-side filters and unique registration sites
/// in the raw sources before Stonecutter preprocessing. No game callbacks run here.
class Ticket24GameplayEventPhaseTraceTest {

    private static final String MAIN = "src/main/java/com/tkisor/nekojs";
    private static final String FABRIC = "src/fabric/java/com/tkisor/nekojs";
    private static final List<String> NEOFORGE_BLOCK_SOURCES = List.of(
            MAIN + "/bindings/event/BlockEvents.java",
            "versions/1.21.1/" + MAIN + "/bindings/event/BlockEvents.java");

    // ---- 1. bridge wiring: every platform bus bound exactly once per family ----

    @Test
    void forgeBridgeBindsEveryPlatformBusOfEachFamilyExactlyOnce() {
        assertBridgeBuses(MAIN + "/bindings/event/ItemEvents.java", "bind",
                "RIGHT_CLICKED", "TOOLTIP", "PICKED_UP_PRE", "PICKED_UP", "DROPPED", "ENTITY_INTERACTED", "FOOD_EATEN");
        assertBridgeBuses(MAIN + "/bindings/event/ItemEvents.java", "bindCancellable", "CAN_PICK_UP");
        assertBridgeBuses(MAIN + "/bindings/event/LevelEvents.java", "bind",
                "LOADED", "UNLOADED", "SAVED", "TICK_PRE", "TICK_POST", "TICK", "EXPLOSION_START", "BEFORE_EXPLOSION",
                "EXPLOSION_DETONATE", "AFTER_EXPLOSION");
        assertBridgeBuses(MAIN + "/bindings/event/PlayerEvents.java", "bind",
                "LOGGED_IN", "LOGGED_OUT", "CHAT", "TICK_POST", "TICK_PRE", "CLONED", "RESPAWNED", "CHANGED_DIMENSION",
                "ADVANCEMENT", "CONTAINER_OPENED", "INVENTORY_OPENED", "CONTAINER_CLOSED", "INVENTORY_CLOSED",
                "ENTITY_INTERACT", "CRAFTED", "SMELTED", "DESTROYED");
        assertBridgeBuses(MAIN + "/bindings/event/CommandEvents.java", "bind", "REGISTER", "COMMAND");
        assertBridgeBuses(MAIN + "/bindings/event/EntityEvents.java", "bind",
                "DAMAGE_POST", "DEATH", "DROPS", "FINALIZE_SPAWN", "TICK_Pre", "TICK_Post", "JOIN_LEVEL", "LEAVE_LEVEL",
                "USE_START", "USE_STOP", "USE_FINISHED", "USE_TICK");
        assertBridgeBuses(MAIN + "/bindings/event/EntityEvents.java", "bindCancellable", "DAMAGE_PRE");
        for (String blockSource : NEOFORGE_BLOCK_SOURCES) {
            assertBridgeBuses(blockSource, "bind", "ENTITY_PLACED", "ENTITY_MULTI_PLACED", "NEIGHBOR_NOTIFY",
                    "FARMLAND_TRAMPLE", "PORTAL_SPAWN", "TOOL_MODIFICATION", "RIGHT_CLICKED", "PLACED", "LEFT_CLICKED",
                    "RANDOM_TICK", "BLOCK_ENTITY_TICK");
            assertBridgeBuses(blockSource, "bindTransformed", "BROKEN");
            assertEquals(1, count(code(blockSource), "NeoForgeSupplementalFluidPlacement::onNative"),
                    "The native fluid placement hook must be registered once in " + blockSource);
        }
        String fluidPlacement = code(MAIN + "/bindings/event/NeoForgeSupplementalFluidPlacement.java");
        assertTrue(fluidPlacement.contains("!event.getLevel().isClientSide() && BlockEvents.FLUID_PLACED.post(event)"),
                "The native fluid placement hook posts its event on the logical server");
    }

    private static void assertBridgeBuses(String source, String method, String... expectedBuses) {
        List<String> actual = Pattern.compile("\\." + method + "\\(\\s*(\\w+)").matcher(code(source)).results()
                .map(match -> match.group(1))
                .sorted()
                .toList();
        assertEquals(List.of(expectedBuses).stream().sorted().toList(), actual, method + " buses in " + source);
    }

    @Test
    void postedObjectAndListenerPostedBusesAreNotBridgeBound() {
        String item = code(MAIN + "/bindings/event/ItemEvents.java");
        assertFalse(item.contains(".bind(MODIFICATION"),
                "ItemEvents.modification is posted-object mode (ticket 39): it must stay off the platform bridge");
        String player = code(MAIN + "/bindings/event/PlayerEvents.java");
        assertFalse(player.contains(".bind(INVENTORY_CHANGED"),
                "PlayerEvents.inventoryChanged is posted by InventoryChangeListener, not bridge-bound");
        String blockAdapter = code(MAIN + "/bindings/event/BlockEvents.java");
        assertFalse(blockAdapter.contains(".bind(MODIFICATION")
                        || blockAdapter.contains(".bind(BlockEvents.MODIFICATION"),
                "BlockEvents.modification is posted-object mode: the adapter must not bridge it");
    }

    @Test
    void manualPostingSitesEachHaveExactlyOneProductionPoster() {
        // capability family: only the mod-bus RegisterCapabilitiesEvent callback posts the payload
        String mod = code(MAIN + "/NekoJSMod.java");
        assertEquals(1, count(mod, "CapabilityEvents.REGISTER.postForCollection("),
                "CapabilityEvents.register has exactly one production poster (onRegisterCapabilities)");

        // goal family: the production posting site is invoked once per loader entry after
        // STARTUP scripts load (declaration inside GoalEvents.java is not a call site)
        assertEquals(1, count(mod, "GoalEvents.postRegister();"),
                "NeoForge entry calls the goal posting site exactly once");
        assertEquals(1, count(code(FABRIC + "/fabric/NekoJSFabricMod.java"), "GoalEvents.postRegister();"),
                "fabric entry calls the goal posting site exactly once");

        // inventoryChanged: only the inventory listener posts it
        List.of(MAIN + "/listener/InventoryChangeListener.java").forEach(path ->
                assertEquals(1, count(code(path), "PlayerEvents.INVENTORY_CHANGED.post("),
                        "inventoryChanged has exactly one poster (the inventory listener)"));

        // The modification families: only the domain owner posts them. This checks the event-side
        // wiring only; the transaction/snapshot acceptance is covered elsewhere.
        String owner = code(MAIN + "/wrapper/event/server/ModificationDomainOwner.java");
        assertEquals(1, count(owner, "ItemEvents.MODIFICATION.postForCollection("),
                "ItemEvents.modification is posted only by the modification domain owner");
        assertEquals(1, count(owner, "BlockEvents.MODIFICATION.postForCollection("),
                "BlockEvents.modification is posted only by the modification domain owner");
        assertEquals(0, count(owner, "ItemEvents.MODIFICATION.post("));
        assertEquals(0, count(owner, "BlockEvents.MODIFICATION.post("));

        // block broken on fabric: the fabric adapter posts the neutral payload and honors cancel
        String fabricBlock = code(FABRIC + "/fabric/event/FabricBlockEventBindings.java");
        assertEquals(1, count(fabricBlock, "BlockEvents.BROKEN"),
                "fabric BlockEvents.broken has exactly one bridge binding (PlayerBlockBreakEvents.BEFORE)");
        assertEquals(1, count(fabricBlock, "bindCancellable("),
                "fabric BlockEvents.broken uses one cancellable bridge binding");
    }

    // ---- 2. side filters on both-logical-side events bound to SERVER buses ----

    @Test
    void serverBoundBothSideEventsCarryTheClientInstanceFilter() {
        assertServerBindings(MAIN + "/bindings/event/ItemEvents.java", "!e.getLevel().isClientSide()",
                "RIGHT_CLICKED", "ENTITY_INTERACTED");
        assertServerBindings(MAIN + "/bindings/event/ItemEvents.java", "e.getEntity().level() instanceof ServerLevel",
                "FOOD_EATEN");
        assertServerBindings(MAIN + "/bindings/event/LevelEvents.java", "!e.getLevel().isClientSide()",
                "LOADED", "UNLOADED", "TICK_PRE", "TICK_POST", "TICK", "EXPLOSION_START", "BEFORE_EXPLOSION",
                "EXPLOSION_DETONATE", "AFTER_EXPLOSION");
        assertServerBindings(MAIN + "/bindings/event/PlayerEvents.java", "!e.getEntity().level().isClientSide()",
                "TICK_PRE", "TICK_POST");
        assertServerBindings(MAIN + "/bindings/event/PlayerEvents.java", "!e.getLevel().isClientSide()", "ENTITY_INTERACT");
        String entitySource = MAIN + "/bindings/event/EntityEvents.java";
        assertServerBindings(entitySource, "!e.getEntity().level().isClientSide()", "TICK_Pre", "TICK_Post");
        assertServerBindings(entitySource, "!e.getEntity().level().isClientSide() || e.getLevel() instanceof ServerLevel",
                "JOIN_LEVEL", "LEAVE_LEVEL");
        assertEquals(2, count(code(entitySource), "api.versioned().when(event -> !event.getEntity().level().isClientSide())"),
                "Versioned join and leave must filter client entities separately from stable delivery");
        for (String blockSource : NEOFORGE_BLOCK_SOURCES) {
            assertServerBindings(blockSource, "!e.getLevel().isClientSide()", "ENTITY_PLACED", "ENTITY_MULTI_PLACED",
                    "NEIGHBOR_NOTIFY", "FARMLAND_TRAMPLE", "PORTAL_SPAWN", "TOOL_MODIFICATION", "RIGHT_CLICKED",
                    "PLACED", "LEFT_CLICKED");
        }
    }

    private static void assertServerBindings(String source, String predicate, String... buses) {
        String text = code(source);
        for (String bus : buses) {
            assertEquals(1, count(text, ".bind(" + bus + ", e -> " + predicate + ")"),
                    bus + " must filter client instances in " + source);
        }
    }

    // ---- 3. fabric adapters and entity behavior mixins exist and carry the families ----

    @Test
    void fabricAdaptersCarryTheFamilySubsetsThroughNeutralPayloads() {
        // entity behavior representatives on fabric: the V2 bindings post the twin buses and
        // the mixins feed them (death drops / finalize spawn / tick / join-leave)
        String entityV2 = code(FABRIC + "/fabric/event/FabricEntityEventBindingsV2.java");
        assertTrue(entityV2.contains("EntityEvents.DROPS.post("),
                "fabric drops route through the V2 bindings posting the twin bus");
        assertTrue(entityV2.contains("EntityEvents.FINALIZE_SPAWN.post("),
                "fabric finalizeSpawn posts the twin bus (spawn behavior representative)");
        assertTrue(entityV2.contains("EntityEvents.TICK_PRE.post(") && entityV2.contains("EntityEvents.TICK_POST.post("),
                "fabric entity tick posts both twin buses");
        assertTrue(entityV2.contains("EntityEvents.LEAVE_LEVEL.post("),
                "fabric leaveLevel posts the twin bus (join/leave lifecycle representative)");
        String entityBindings = code(FABRIC + "/fabric/event/FabricEntityEventBindings.java");
        assertTrue(entityBindings.contains("ServerLivingEntityEvents.ALLOW_DEATH.register(")
                        && entityBindings.contains("!DEATH.post("),
                "Fabric's native death callback posts its versioned event and honors cancellation");
        assertTrue(entityBindings.contains("DEATH.postStableModuleCancellable(")
                        && code(FABRIC + "/fabric/mixin/MixinLivingEntityDeath.java")
                                .contains("FabricEntityEventBindings.postStableDeath("),
                "Fabric's stable death uses its cancellable pre-death mixin route");
        assertTrue(entityBindings.contains("DAMAGE_PRE.post(")
                        && code(FABRIC + "/fabric/mixin/MixinLivingDamageEvents.java")
                                .contains("FabricEntityEventBindings.filterDamage("),
                "Fabric's damage pre hook posts via the adapter");
        assertTrue(entityBindings.contains("DAMAGE_POST.post(")
                        && code(FABRIC + "/fabric/mixin/MixinLivingDamagePost.java")
                                .contains("FabricEntityEventBindings.withDamagePost("),
                "Fabric's accepted damage posts via the adapter");
        assertTrue(entityBindings.contains("JOIN_LEVEL.postStableModuleCancellable(")
                        && code(FABRIC + "/fabric/mixin/MixinPersistentEntityJoin.java")
                                .contains("FabricEntityEventBindings.postJoinLevelPre("),
                "Fabric's stable join runs before insertion and can cancel");
        String serverLevelMixin = code(FABRIC + "/fabric/mixin/ServerLevelMixin.java");
        assertTrue(entityBindings.contains("JOIN_LEVEL.postIgnoringCancellation(")
                        && serverLevelMixin.contains("FabricEntityEventBindings.postVersionedJoinLevel("),
                "Fabric's versioned join uses its notification route");
        assertTrue(serverLevelMixin.contains("@Inject(method = \"addPlayer\", at = @At(\"TAIL\")")
                        && serverLevelMixin.contains("FabricEntityEventBindings.postVersionedJoinLevel(player, (ServerLevel) (Object) this)"),
                "Fabric ServerLevelMixin must post versioned joinLevel at addPlayer TAIL");

        String fabricServerEvents = code(FABRIC + "/bindings/event/ServerEvents.java");
        assertTrue(fabricServerEvents.contains("GROUP.server(\"lootTables\", LootTableEventJS.class"),
                "Fabric ServerEvents must declare the lootTables bus");
        String fabricServerBindings = code(FABRIC + "/fabric/event/FabricServerEventBindings.java");
        assertTrue(fabricServerBindings.contains("LootTableEvents.REPLACE.register(")
                        && fabricServerBindings.contains("LootTableEventJS.applyPendingReplacement(")
                        && fabricServerBindings.contains("LootTableEdits.collect(")
                        && fabricServerBindings.contains("ServerEvents.LOOT_TABLES.post(event)"),
                "FabricServerEventBindings must dispatch ServerEvents.lootTables and apply replacements via LootTableEvents.REPLACE");

        assertTrue(Files.isRegularFile(ROOT.resolve(FABRIC + "/fabric/mixin/MixinLivingEntityDeathDrops.java")),
                "the fabric death-drops mixin exists (drops family source trace)");
        assertTrue(Files.isRegularFile(ROOT.resolve(FABRIC + "/fabric/mixin/MixinMobFinalizeSpawn.java")),
                "the fabric finalize-spawn mixin exists");
        assertTrue(Files.isRegularFile(ROOT.resolve(FABRIC + "/fabric/mixin/MixinEntityTick.java")),
                "the fabric entity tick mixin exists");
        assertTrue(Files.isRegularFile(ROOT.resolve(FABRIC + "/fabric/mixin/MixinEntity.java")),
                "the fabric join/leave level mixin carrier exists");

        // player / level / command / item families have their fabric bindings classes
        for (String adapter : List.of(
                "FabricServerEventBindings", "FabricPlayerEventBindings", "FabricLevelEventBindings",
                "FabricLevelEventBindingsV2", "FabricCommandEventBindings", "FabricItemEventBindings",
                "FabricItemEventBindingsV2", "FabricBlockEventBindings")) {
            assertTrue(Files.isRegularFile(ROOT.resolve(FABRIC + "/fabric/event/" + adapter + ".java")),
                    "fabric adapter missing: " + adapter);
        }

        assertEquals(1, count(code(FABRIC + "/fabric/FabricCorePlugin.java"), "CapabilityEvents.GROUP"),
                "Fabric registers its native lookup capability family exactly once");
        assertEquals(1, count(code(FABRIC + "/fabric/NekoJSFabricMod.java"), "CapabilityEvents.postAndApply();"),
                "Fabric commits capability providers once after startup registries drain");
    }

    // ---- 4. no second registration path ----

    @Test
    void familyGroupsAreDeclaredOnlyInTheirLegalSites() throws IOException {
        record Family(String name, int expected) {}
        List<Family> families = List.of(
                new Family("BlockEvents", 3), new Family("CapabilityEvents", 2),
                new Family("GoalEvents", 1), new Family("LevelEvents", 2),
                new Family("CommandEvents", 2), new Family("ItemEvents", 3),
                new Family("PlayerEvents", 3), new Family("EntityEvents", 3));

        Map<String, Map<String, Integer>> sites = new HashMap<>();
        for (Family family : families) sites.put(family.name(), new TreeMap<>());
        for (String root : List.of("src/main/java", "src/fabric/java", "versions")) {
            try (var paths = Files.walk(ROOT.resolve(root))) {
                for (Path path : paths.filter(p -> p.toString().endsWith(".java"))
                        .filter(p -> !p.toString().contains("build")).toList()) {
                    String relative = ROOT.relativize(path).toString().replace('\\', '/');
                    String source = code(relative);
                    for (Family family : families) {
                        int hits = count(source, "EventGroup.of(\"" + family.name() + "\")");
                        if (hits > 0) sites.get(family.name()).put(relative, hits);
                    }
                }
            }
        }
        for (Family family : families) {
            Map<String, Integer> owners = sites.get(family.name());
            assertEquals(family.expected(), owners.values().stream().mapToInt(Integer::intValue).sum(),
                    () -> family.name() + " declaration counts by source: " + owners);
        }
        for (String site : List.of(MAIN + "/bindings/event/BlockEvents.java",
                FABRIC + "/bindings/event/BlockEvents.java",
                "versions/1.21.1/" + MAIN + "/bindings/event/BlockEvents.java")) {
            assertEquals(1, sites.get("BlockEvents").getOrDefault(site, 0),
                    "Each mutually exclusive platform source owns exactly one BlockEvents group: " + site);
        }
    }
}
