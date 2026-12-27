package com.tkisor.nekojs.stage;

import com.tkisor.nekojs.api.data.NekoId;
import com.tkisor.nekojs.api.stage.StableStageGatesEvent;
import com.tkisor.nekojs.api.stage.StageScope;
import com.tkisor.nekojs.core.stage.ClientStageMirror;
import com.tkisor.nekojs.core.stage.gate.CompiledStageGateSnapshot;
import com.tkisor.nekojs.core.stage.gate.StageRegistryAccess;
import com.tkisor.nekojs.core.stage.gate.StageWireProtocol;
import com.tkisor.nekojs.testfixture.IsolatedNativeLoaderMetadata;
import com.tkisor.nekojs.testfixture.VanillaRegistryProbe;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

@Tag("platform-gate")
class StageTooltipScopeTest {
    @BeforeAll
    static void bootstrap() throws Exception {
        try (var metadata = IsolatedNativeLoaderMetadata.open()) {
            if (!VanillaRegistryProbe.registryMetadataAvailable()) {
                fail("Item tooltips require initialized registries", VanillaRegistryProbe.metadataFailure());
            }
        }
//? if >=26 {
        var beacon = net.minecraft.core.registries.BuiltInRegistries.ITEM.listElements()
                .filter(holder -> holder.value() == Items.BEACON).findFirst().orElseThrow();
        if (!beacon.areComponentsBound()) {
            beacon.bindComponents(net.minecraft.core.component.DataComponentMap.builder()
                    .set(net.minecraft.core.component.DataComponents.MAX_STACK_SIZE, 64).build());
        }
//?}
    }

    @AfterEach
    void clearMirror() {
        StageWireProtocol.clearCachedSummary(ClientStageMirror.SHARED);
        ClientStageMirror.SHARED.clear();
    }

    @Test
    void visibleUnnamedItemTooltipMatchesServerForEveryScopeAndHolderCombination() {
        var mirror = ClientStageMirror.SHARED;
        var stack = new ItemStack(Items.BEACON);
        var id = NekoId.of("minecraft", "beacon");
        for (StageScope scope : StageScope.values()) {
            var gates = new StableStageGatesEvent();
            gates.item(NekoId.of("test", "beacon"), "phase1").item(id).scope(scope).showInViewer();
            var snapshot = CompiledStageGateSnapshot.compile(
                    gates.buildDeclarations(), Set.of(), Map.of(), StageRegistryAccess.PERMISSIVE);
            for (int holders = 0; holders < 4; holders++) {
                boolean player = (holders & 1) != 0;
                boolean server = (holders & 2) != 0;
                StageWireProtocol.applyOnClient(StageWireProtocol.encodeFullSync(
                        player ? Set.of("phase1") : Set.of(), Map.of(),
                        server ? Set.of("phase1") : Set.of(), Map.of(), snapshot), mirror);

                String context = scope + " with player=" + player + " and server=" + server;
                boolean allowed = snapshot.canUseItem(id, mirror.playerView(), mirror.serverView());
                assertEquals(scope.evaluate(player, server), allowed, context);
                assertFalse(mirror.isItemHidden(id), context);
                assertNull(mirror.lockedItemName(id), context);
                assertEquals(List.of("phase1"), mirror.requiredStagesForItem(id), context);
                var tooltip = new ArrayList<Component>();
                tooltip.add(Component.literal("Beacon"));
                StageGateEnforcer.appendClientItemStageTooltip(stack, tooltip);
                assertEquals("Beacon", tooltip.getFirst().getString(), context);
                assertEquals(allowed ? 1 : 2, tooltip.size(), context);
                if (!allowed) assertTrue(tooltip.getLast().getString().contains("phase1"), context);
            }
        }
    }
}
