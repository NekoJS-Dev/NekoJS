package com.tkisor.nekojs.fabric.event;

import com.mojang.brigadier.CommandDispatcher;
import com.tkisor.nekojs.bindings.event.CommandEvents;
import com.tkisor.nekojs.bindings.event.StableCommandBridge;
import com.tkisor.nekojs.wrapper.event.server.CommandRegistryEventJS;
import net.minecraft.commands.CommandSourceStack;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FabricEventDispatchTest {
    @Test
    void earlyTreeIsReplayedOnlyOnceEvenWhenAListenerReinstallsIt() {
        var dispatcher = new CommandDispatcher<CommandSourceStack>();
        var stale = StableCommandBridge.acquireServerSlot(dispatcher, "old", 0, context -> 1);
        var seen = new ArrayList<CommandRegistryEventJS>();
        var bus = CommandEvents.REGISTER.bus();
        var token = bus.listen(event -> {
            seen.add(event);
            assertFalse(stale.isActive());
            if (seen.size() == 1) FabricCommandRegistrations.postInstalled(dispatcher);
        });
        try {
            FabricCommandRegistrations.onRegister(dispatcher, null, "ALL", true);
            FabricCommandRegistrations.postInstalled(new CommandDispatcher<>());
            assertTrue(seen.isEmpty());
            assertTrue(stale.isActive());

            FabricCommandRegistrations.postInstalled(dispatcher);
            FabricCommandRegistrations.postInstalled(dispatcher);
            assertEquals(1, seen.size());
            var event = seen.getFirst();
            assertSame(dispatcher, event.getDispatcher());
            assertEquals("ALL", event.getCommandSelection());
            assertFalse(FabricCommandEventBindings.isInstalledRegistration(event));
        } finally {
            bus.unregister(token);
        }
    }

    @Test
    void liveTreeNotifiesJavaAtBuildTimeAndDeactivatesSlotsEvenWithoutListeners() {
        var dispatcher = new CommandDispatcher<CommandSourceStack>();
        var seen = new ArrayList<String>();
        var bus = CommandEvents.REGISTER.bus();
        var token = bus.listen(event -> seen.add(event.getCommandSelection()));
        try {
            FabricCommandRegistrations.onRegister(dispatcher, null, "DEDICATED", false);
            assertEquals(List.of("DEDICATED"), seen);
            FabricCommandRegistrations.postInstalled(dispatcher);
            assertEquals(List.of("DEDICATED"), seen);
        } finally {
            bus.unregister(token);
        }
        var stale = StableCommandBridge.acquireServerSlot(dispatcher, "old", 0, context -> 1);
        FabricCommandRegistrations.postInstalled(dispatcher);
        assertFalse(stale.isActive());
    }

    @Test
    void javaPlacementListenersNeedOnlyThePayloadsTheirBusesCanReceive() {
        var alias = FabricBlockEventBindingsV2.ENTITY_PLACED.bus();
        var multi = FabricBlockEventBindingsV2.ENTITY_MULTI_PLACED.bus();
        var aliasToken = alias.listen(event -> {});
        try {
            assertTrue(FabricBlockEventBindingsV2.hasPlacementAliasListeners());
            assertFalse(FabricBlockEventBindingsV2.hasStablePlacementListeners());

            var multiToken = multi.listen(event -> {});
            try {
                assertTrue(FabricBlockEventBindingsV2.hasStablePlacementListeners());
            } finally {
                multi.unregister(multiToken);
            }
        } finally {
            alias.unregister(aliasToken);
        }
    }
}
