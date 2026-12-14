package com.tkisor.nekojs.wrapper.event.server;

import com.tkisor.nekojs.core.modification.ModificationDeclaration;
import com.tkisor.nekojs.network.NekoScriptPayload;
import com.tkisor.nekojs.network.NetworkMessageHandler;
import com.tkisor.nekojs.testfixture.VanillaRegistryProbe;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class ModificationSyncWireTest {
    @Test
    void integratedServerOwnsTheBaselineButRemoteClientsStillApplyAndRestore() {
        assumeTrue(VanillaRegistryProbe.registryMetadataAvailable(), "vanilla registries unavailable");
        var state = Blocks.STONE.defaultBlockState();
        float original = state.getDestroySpeed(null, null);
        var changes = List.of(new ModificationDeclaration("block", "minecraft:stone",
                Map.of("hardness", original + 1), null));
        var apply = new NekoScriptPayload(ModificationSyncWire.CHANNEL, ModificationSyncWire.encode(1, changes));
        var clear = new NekoScriptPayload(ModificationSyncWire.CHANNEL, ModificationSyncWire.encode(2, List.of()));
        var local = connection(true);
        var remote = connection(false);
        try (var server = new ModificationDomainOwner()) {
            server.apply(changes);
            NetworkMessageHandler.postClientEvent(apply, local);
            assertEquals(original + 1, state.getDestroySpeed(null, null));
            server.apply(List.of());
            NetworkMessageHandler.postClientEvent(clear, local);
            assertEquals(original, state.getDestroySpeed(null, null));
        }
        try {
            NetworkMessageHandler.postClientEvent(apply, remote);
            assertEquals(original + 1, state.getDestroySpeed(null, null));
            NetworkMessageHandler.postClientEvent(clear, remote);
            assertEquals(original, state.getDestroySpeed(null, null));
        } finally {
            ModificationSyncWire.disconnectClient(remote);
        }
    }

    @Test
    void disconnectRestoresTheBaselineWithoutWaitingForAnEmptySnapshot() {
        assumeTrue(VanillaRegistryProbe.registryMetadataAvailable(), "vanilla registries unavailable");
        var state = Blocks.STONE.defaultBlockState();
        float original = state.getDestroySpeed(null, null);
        var first = connection(false);
        var second = connection(false);
        try {
            NetworkMessageHandler.postClientEvent(hardness(original + 1), first);
            assertEquals(original + 1, state.getDestroySpeed(null, null));
            NetworkMessageHandler.postClientEvent(hardness(original + 2), second);
            assertEquals(original + 2, state.getDestroySpeed(null, null));
            ModificationSyncWire.disconnectClient(first);
            assertEquals(original + 2, state.getDestroySpeed(null, null));
            ModificationSyncWire.disconnectClient(second);
            assertEquals(original, state.getDestroySpeed(null, null));
        } finally {
            ModificationSyncWire.disconnectClient(first);
            ModificationSyncWire.disconnectClient(second);
        }
    }

    private static NekoScriptPayload hardness(float value) {
        var changes = List.of(new ModificationDeclaration("block", "minecraft:stone",
                Map.of("hardness", value), null));
        return new NekoScriptPayload(ModificationSyncWire.CHANNEL, ModificationSyncWire.encode(1, changes));
    }

    private static Connection connection(boolean local) {
        return new Connection(PacketFlow.CLIENTBOUND) {
            @Override public boolean isMemoryConnection() { return local; }
            @Override public boolean isConnected() { return true; }
        };
    }

    @Test
    void committedDeclarationsRoundTripThroughTheNetworkWire() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("maxStackSize", 16);
        properties.put("rarity", "epic");
        properties.put("nested", Map.of("enabled", true));
        List<ModificationDeclaration> expected = List.of(
                new ModificationDeclaration("item", "minecraft:diamond", properties, "server_scripts/main.js"),
                new ModificationDeclaration("block", "minecraft:redstone_lamp", Map.of("lightEmission", 7), null));

        List<ModificationDeclaration> actual = ModificationSyncWire.decode(
                ModificationSyncWire.getStringOr(ModificationSyncWire.encode(4L, expected), "declarations", ""));

        assertEquals(expected.size(), actual.size());
        assertEquals(expected.get(0).kind(), actual.get(0).kind());
        assertEquals(expected.get(0).targetId(), actual.get(0).targetId());
        assertEquals(16, actual.get(0).properties().get("maxStackSize"));
        assertEquals("epic", actual.get(0).properties().get("rarity"));
        assertEquals(true, ((Map<?, ?>) actual.get(0).properties().get("nested")).get("enabled"));
        assertEquals(7, actual.get(1).properties().get("lightEmission"));
    }
}
