// 26.x only (the block example and block parity are 26.x APIs).
//? if >=26 {
package com.tkisor.nekojs.wrapper.event.server;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.bindings.event.BlockEvents;
import com.tkisor.nekojs.bindings.event.ItemEvents;
import com.tkisor.nekojs.core.pack.PackScriptView;
import com.tkisor.nekojs.testfixture.VanillaRegistryProbe;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Checks item and block modifications, equivalence of property writes and setters,
/// and restoration of baseline values when a reload removes a declaration.
/// Skipped when vanilla registries are unavailable.
class Ticket39ModificationExamplesTest {

    /** Item component modification through the explicit versioned event module. */
    private static final String ITEM_EXAMPLE = """
            const { ItemEvents } = require('nekojs:event/versioned');
            ItemEvents.modification(event => {
              event.modify('minecraft:diamond', item => {
                item.maxStackSize = 16
                item.rarity = 'epic'
              })
              event.modify('minecraft:golden_apple', item => {
                item.maxStackSize = 1
                item.maxDamage = 32
              })
              event.modify('minecraft:stick', item => {
                item.food = { nutrition: 4, saturation: 0.6, canAlwaysEat: true, eatSeconds: 1.6 }
              })
              event.modify('minecraft:blaze_rod', item => {
                item.tool = { miningSpeed: 6 }
                item.attackDamage = 6
                item.attackSpeed = -2.4
              })
            })
            """;

    /** Equivalent setter and Bean-property declarations. */
    private static final String PARITY_EXAMPLE = """
            const { ItemEvents } = require('nekojs:event/versioned');
            ItemEvents.modification(event => {
              event.modify('minecraft:diamond', item => {
                item.maxStackSize = 16
                item.rarity = 'epic'
              })
              event.modify('minecraft:emerald', item => {
                item.setMaxStackSize(16)
                item.setRarity('epic')
              })
            })
            """;

    /** Block property modifications collected through the same module contract. */
    private static final String BLOCK_EXAMPLE = """
            const { BlockEvents } = require('nekojs:event/versioned');
            BlockEvents.modification(event => {
              event.modify('minecraft:stone', block => {
                block.hardness = 2.0
                block.resistance = 8.0
                block.requiresTool = true
              })
              event.modify('minecraft:redstone_lamp', block => {
                block.lightLevel = 7
              })
              event.modify('minecraft:oak_fence', block => {
                block.friction = 0.9
                block.jumpFactor = 1.1
              })
            })
            """;

    /** Initial declaration removed by the later recovery generation. */
    private static final String REMOVAL_EXAMPLE = """
            const { ItemEvents } = require('nekojs:event/versioned');
            ItemEvents.modification(event => {
              event.modify('minecraft:diamond', item => item.setMaxStackSize(16))
            })
            """;

    @TempDir
    Path gameDir;
    private Ticket39ModificationScriptHarness harness;

    @BeforeAll
    static void initPlatform() {
        Ticket39ModificationScriptHarness.ensurePlatformInitialized();
    }

    @BeforeEach
    void setUp() throws Exception {
        Assumptions.assumeTrue(VanillaRegistryProbe.available(),
                "vanilla registries unavailable in this JVM (no FML loader?)");
        assertFalse(ItemEvents.MODIFICATION.hasListeners(), "The item collection bus must be isolated");
        assertFalse(BlockEvents.MODIFICATION.hasListeners(), "The block collection bus must be isolated");
        harness = new Ticket39ModificationScriptHarness(gameDir, Map.of("BlockEvents", BlockEvents.GROUP));
    }

    @AfterEach
    void tearDown() {
        if (harness != null) {
            harness.close();
            assertFalse(ItemEvents.MODIFICATION.hasListeners(), "A fixture item listener survived teardown");
            assertFalse(BlockEvents.MODIFICATION.hasListeners(), "A fixture block listener survived teardown");
        }
    }

    private void run(String script) throws Exception {
        harness.writeServerScript(script);
        harness.manager.discoverScripts();
        harness.manager.loadScripts();
        assertExampleExecuted();
        harness.applyInitialPlan();
        assertEquals(ModificationDomainOwner.Outcome.APPLIED, harness.owner.lastDiagnostics().outcome(),
                "example must commit at the startup collection point: " + harness.owner.lastDiagnostics());
    }

    private void assertExampleExecuted() {
        var view = harness.manager.packRuntimeView();
        assertFalse(view.activeFailed());
        assertEquals(1, view.entries().size(), view.toString());
        var entry = view.entries().getFirst();
        assertEquals(harness.entry, entry.source());
        assertEquals("nekojs:server/src/example.js", entry.scriptId());
        assertEquals(PackScriptView.Status.EXECUTED, entry.status(), entry.toString());
    }

    private static int maxStack(Item item) {
        return item.components().getOrDefault(DataComponents.MAX_STACK_SIZE, 1);
    }

    @Test
    void itemModificationExampleCommitsThroughTheAdapter() throws Exception {
        run(ITEM_EXAMPLE);
        assertEquals(16, maxStack(Items.DIAMOND));
        assertEquals("epic", Items.DIAMOND.components().get(DataComponents.RARITY).getSerializedName());
        assertEquals(1, maxStack(Items.GOLDEN_APPLE));
        assertEquals(32, Items.GOLDEN_APPLE.components().getOrDefault(DataComponents.MAX_DAMAGE, 0));
        assertEquals(4, Items.STICK.components().get(DataComponents.FOOD).nutrition());
        assertEquals(6.0, Items.BLAZE_ROD.components().get(DataComponents.ATTRIBUTE_MODIFIERS)
                .compute(Attributes.ATTACK_DAMAGE, 0.0,
                        EquipmentSlot.MAINHAND), 1.0e-9,
                "attackDamage declaration reaches the real attribute component");
    }

    @Test
    void setterPropertyParityExampleProducesTheSameAppliedResult() throws Exception {
        run(PARITY_EXAMPLE);
        assertEquals(16, maxStack(Items.DIAMOND));
        assertEquals(16, maxStack(Items.EMERALD),
                "explicit-setter form commits through the same setter/declaration path");
        assertEquals(Items.DIAMOND.components().get(DataComponents.RARITY),
                Items.EMERALD.components().get(DataComponents.RARITY));
    }

    @Test
    void blockModificationExampleCommitsThroughTheAdapter() throws Exception {
        run(BLOCK_EXAMPLE);
        assertEquals(2.0f, Blocks.STONE.defaultBlockState().getDestroySpeed(null, null), 0.0f);
        assertEquals(2.0f, Blocks.STONE.defaultDestroyTime(), 0.0f);
        assertEquals(Set.of(7), lightValuesOf(Blocks.REDSTONE_LAMP));
        assertEquals(0.9f, Blocks.OAK_FENCE.getFriction(), 0.0f);
    }

    @Test
    void declarationRemovalExampleRestoresTheBaseline() throws Exception {
        run(REMOVAL_EXAMPLE);
        assertEquals(16, maxStack(Items.DIAMOND));

        long previous = harness.manager.generationId();
        assertTrue(ItemEvents.MODIFICATION.hasListeners());
        harness.writeServerScript("global.noModification = true\n");
        assertEquals(List.of(), harness.manager.reloadWithCleanupReport());
        assertEquals(previous + 1, harness.manager.generationId());
        assertExampleExecuted();
        assertEquals(Boolean.TRUE, harness.globals.storeFor(ScriptType.SERVER).get("noModification"));
        assertFalse(ItemEvents.MODIFICATION.hasListeners(), "The previous declaration must retire on reload");
        assertEquals(64, maxStack(Items.DIAMOND));
        assertEquals(ModificationDomainOwner.Outcome.RESTORED, harness.owner.lastDiagnostics().outcome());
        assertEquals(List.of("item:minecraft:diamond"), harness.owner.lastDiagnostics().restoredTargets());
    }

    @Test
    void isolatedDiscoveryPreservesSiblingScriptsAndCloseRestoresTheBaseline() throws Exception {
        var other = Files.createDirectories(gameDir.resolve("nekojs/server_scripts/src/other")).resolve("main.js");
        String source = "throw new Error('The fixture must not execute another script')\n";
        Files.writeString(other, source);
        var original = Items.DIAMOND.components();
        run(REMOVAL_EXAMPLE);
        assertEquals(16, maxStack(Items.DIAMOND));
        harness.close();
        assertEquals(original, Items.DIAMOND.components());
        assertEquals(source, Files.readString(other));
    }

    private static Set<Integer> lightValuesOf(Block block) {
        return block.getStateDefinition().getPossibleStates().stream()
                .map(BlockState::getLightEmission)
                .collect(Collectors.toUnmodifiableSet());
    }
}
//?}
