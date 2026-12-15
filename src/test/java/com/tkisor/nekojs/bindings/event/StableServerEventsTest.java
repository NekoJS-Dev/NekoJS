package com.tkisor.nekojs.bindings.event;

import com.google.gson.JsonObject;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.data.BindingExposure;
import com.tkisor.nekojs.api.data.NekoId;
import com.tkisor.nekojs.api.event.EventGroupRegistry;
import com.tkisor.nekojs.api.event.ModuleEventGroup;
import com.tkisor.nekojs.api.event.StableCommandRegistrationEvent;
import com.tkisor.nekojs.api.event.StableServerLifecycleEvent;
import com.tkisor.nekojs.api.event.StableServerTickEvent;
import com.tkisor.nekojs.api.recipe.RecipeJsonValue;
import com.tkisor.nekojs.api.recipe.StableRecipeEvent;
import com.tkisor.nekojs.core.api.ModuleEventGroupProxy;
import com.tkisor.nekojs.core.lifecycle.ScriptLifecycleGate;
import com.tkisor.nekojs.core.stage.gate.InlineRecipeStageRegistry;
import com.tkisor.nekojs.script.ScriptContextRegistry;
import com.tkisor.nekojs.script.ScriptOwner;
import com.tkisor.nekojs.stage.StableRecipeEventProjection;
import com.tkisor.nekojs.wrapper.event.server.RecipeEventJS;
import graal.graalvm.polyglot.Context;
import net.minecraft.SharedConstants;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedServer;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.tkisor.nekojs.testfixture.IsolatedNativeLoaderMetadata;
import graal.graalvm.polyglot.proxy.ProxyExecutable;
import sun.misc.Unsafe;
import static org.junit.jupiter.api.Assertions.*;

// Native server initialization must not share the ordinary suite's partial vanilla bootstrap.
@Tag("platform-gate")
class StableServerEventsTest {
    @Test
    void nativeTickCountProjectsDirectlyWithoutPhaseStateOrNativePayloadLeaks() throws Exception {
        var registry = new EventGroupRegistry.Impl().scopedTo("nekojs");
        var server = nativeServer(37);
//? if neoforge {
        new com.tkisor.nekojs.core.NekoJSCorePlugin().registerEvents(registry);
        var pre = ServerEvents.TICK_PRE;
        var post = ServerEvents.TICK_POST;
        var starting = ServerEvents.STARTING;
        var prePayload = new net.neoforged.neoforge.event.tick.ServerTickEvent.Pre(() -> true, server);
        var postPayload = new net.neoforged.neoforge.event.tick.ServerTickEvent.Post(() -> true, server);
//?} else {
        /*new com.tkisor.nekojs.fabric.FabricCorePlugin().registerEvents(registry);
        var pre = com.tkisor.nekojs.fabric.event.FabricServerEventBindings.TICK_PRE;
        var post = com.tkisor.nekojs.fabric.event.FabricServerEventBindings.TICK_POST;
        var starting = com.tkisor.nekojs.fabric.event.FabricServerEventBindings.STARTING;
        var prePayload = new com.tkisor.nekojs.wrapper.event.server.ServerTickEventJS(server);
        var postPayload = new com.tkisor.nekojs.wrapper.event.server.ServerTickEventJS(server);
*///?}
        var publication = registry.moduleGroups().stream()
                .filter(group -> group.category() == BindingExposure.Category.STABLE
                        && group.group().name().equals("ServerEvents"))
                .findFirst().orElseThrow();
        assertEquals("nekojs:event/stable", publication.moduleId());
        var versioned = registry.moduleGroups().stream()
                .filter(group -> group.category() == BindingExposure.Category.VERSION
                        && group.group().name().equals("ServerEvents"))
                .findFirst().orElseThrow();
        assertEquals("nekojs:event/versioned", versioned.moduleId());
        assertEquals(registry.view().get("nekojs:ServerEvents").viewBuses().keySet(), versioned.events());
        assertTrue(versioned.events().containsAll(Set.of("tickPre", "tickPost", "recipes")));
        for (var source : registry.view().values()) {
            var nativePublication = registry.moduleGroups().stream()
                    .filter(group -> group.category() == BindingExposure.Category.VERSION
                            && group.group().name().equals(source.name()))
                    .findFirst().orElseThrow();
            var stablePublication = registry.moduleGroups().stream()
                    .filter(group -> group.category() == BindingExposure.Category.STABLE
                            && group.group().name().equals(source.name()))
                    .findFirst();
            assertTrue(source.viewBuses().keySet().containsAll(nativePublication.events()), source.name());
            LinkedHashSet<String> publishedEvents = new LinkedHashSet<>(nativePublication.events());
            publishedEvents.addAll(stablePublication.map(ModuleEventGroup::events).orElse(Set.of()));
            assertEquals(source.viewBuses().keySet(), publishedEvents, source.name());
//? if neoforge {
            assertEquals(source.viewBuses().keySet(), nativePublication.events(), source.name());
//?}
        }
        assertEquals(Set.of(
                "tickPre", "tickPost",
                "aboutToStart", "starting", "started", "stopping", "stopped",
                "datapackSync", "tagsUpdated", "lootTableLoad", "recipes"), publication.events());
        assertTrue(publication.available(ScriptType.SERVER));
        assertFalse(publication.available(ScriptType.CLIENT));
        assertFalse(publication.available(ScriptType.STARTUP));
        assertFalse(publication.available(ScriptType.TEST));
        assertEquals(StableServerTickEvent.class, publication.views().get("tickPre").type());
        assertEquals(StableServerTickEvent.class, publication.views().get("tickPost").type());
        assertEquals(StableRecipeEvent.class, publication.views().get("recipes").type());
        assertFalse(versioned.views().containsKey("recipes"));
        assertLifecycleViews(publication, versioned, server);
        var raw = new ArrayList<Object>();
        try (var context = Context.newBuilder("js").allowAllAccess(true).build()) {
            ScriptContextRegistry.bind(context, ScriptType.SERVER);
            try {
                context.getBindings("js").putMember("stable", new ModuleEventGroupProxy(context, publication, ScriptType.SERVER));
                context.getBindings("js").putMember("versioned", new ModuleEventGroupProxy(context, versioned, ScriptType.SERVER));
                context.getBindings("js").putMember("recordRaw", (ProxyExecutable) values -> {
                    raw.add(values[0].asHostObject());
                    return null;
                });
                context.eval("js", """
                        globalThis.seen = [];
                        stable.tickPre(e => {
                            globalThis.retained = e;
                            seen.push(e.tick, typeof e.server, typeof e.getServer);
                            try { e.tick = 123; } catch (_) {}
                            seen.push(e.tick);
                        });
                        stable.tickPost(e => seen.push(e.tick));
                        versioned.tickPre(e => recordRaw(e));
                        versioned.tickPost(e => recordRaw(e));
                        """);
                pre.post(prePayload);
//? if fabric {
                /*com.tkisor.nekojs.fabric.event.FabricServerEventBindings.postStableTickPre(server);
*///?}
                post.post(postPayload);
                assertEquals("[37,\"undefined\",\"undefined\",37,37]", context.eval("js", "JSON.stringify(seen)").asString());
                assertEquals(2, raw.size());
                assertSame(prePayload, raw.getFirst());
                assertSame(postPayload, raw.getLast());
                setNativeTick(server, 91);
                post.post(postPayload);
                assertEquals("[37,\"undefined\",\"undefined\",37,37,91]", context.eval("js", "JSON.stringify(seen)").asString());
                assertEquals(37, context.eval("js", "retained.tick").asInt());
                raw.clear();
                context.eval("js", """
                        seen.length = 0;
                        stable.aboutToStart(e => seen.push(e.stage, e.tick));
                        stable.starting(e => seen.push(e.stage, e.tick));
                        versioned.starting(e => recordRaw(e));
                        """);
//? if neoforge {
                var nativeStarting = new net.neoforged.neoforge.event.server.ServerStartingEvent(server);
                ServerEvents.ABOUT_TO_START.post(new net.neoforged.neoforge.event.server.ServerAboutToStartEvent(server));
                starting.post(nativeStarting);
//?} else {
                /*var nativeStarting = new com.tkisor.nekojs.wrapper.event.server.ServerLifecycleEventJS(server);
                starting.post(nativeStarting);
                com.tkisor.nekojs.fabric.event.FabricServerEventBindings.postStableAboutToStart(server);
                com.tkisor.nekojs.fabric.event.FabricServerEventBindings.postStableStarting(server);
*///?}
                assertEquals(1, raw.size());
                assertSame(nativeStarting, raw.getFirst());
                assertEquals("[\"about_to_start\",91,\"starting\",91]",
                        context.eval("js", "JSON.stringify(seen)").asString());
                assertEquals("function", context.eval("js", "typeof stable.recipes").asString());
                assertEquals("function", context.eval("js", "typeof versioned.recipes").asString());
            } finally {
                publication.group().clearListeners(ScriptType.SERVER);
                ScriptContextRegistry.unbind(context);
            }
        }
        assertFalse(pre.hasListeners());
        assertFalse(post.hasListeners());
        assertFalse(starting.hasListeners());
    }

    private static void assertLifecycleViews(ModuleEventGroup stable, ModuleEventGroup versioned, MinecraftServer server) {
//? if neoforge {
        var sources = Map.of(
                "aboutToStart", new net.neoforged.neoforge.event.server.ServerAboutToStartEvent(server),
                "starting", new net.neoforged.neoforge.event.server.ServerStartingEvent(server),
                "started", new net.neoforged.neoforge.event.server.ServerStartedEvent(server),
                "stopping", new net.neoforged.neoforge.event.server.ServerStoppingEvent(server),
                "stopped", new net.neoforged.neoforge.event.server.ServerStoppedEvent(server));
//?} else {
        /*var source = new com.tkisor.nekojs.wrapper.event.server.ServerLifecycleEventJS(server);
        var sources = Map.of("aboutToStart", source, "starting", source, "started", source,
                "stopping", source, "stopped", source);
*///?}
        sources.forEach((name, event) -> {
            String stage = name.equals("aboutToStart") ? "about_to_start" : name;
            assertEquals(new StableServerLifecycleEvent(stage, server.getTickCount()),
                    stable.views().get(name).converter().apply(event), name);
//? if neoforge {
            assertTrue(stable.deliveryFilters().get(name).test(event), name);
//?} else {
            /*assertFalse(stable.deliveryFilters().get(name).test(event), name);
            assertTrue(versioned.deliveryFilters().get(name).test(event), name);
*///?}
        });
    }

    @Test
    void stableRecipeProjectionSupportsShapedCustomReplaceModifyAndRemove() throws Exception {
        try (var metadata = IsolatedNativeLoaderMetadata.open()) {
            SharedConstants.tryDetectVersion();
            Bootstrap.bootStrap();
        }
        var registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
//? if >=26 {
        var defaultComponents = net.minecraft.core.component.DataComponentMap.builder()
                .set(net.minecraft.core.component.DataComponents.MAX_STACK_SIZE, 64)
                .build();
        BuiltInRegistries.ITEM.listElements().forEach(holder -> {
            if (!holder.areComponentsBound()) {
                holder.bindComponents(defaultComponents);
            }
        });
//?}
        var rawEvent = new RecipeEventJS(new HashMap<>(), registries);
        StableRecipeEvent stable = new StableRecipeEventProjection(rawEvent);

        stable.shaped("4x minecraft:stick", List.of("P", "P"), Map.of("P", "minecraft:oak_planks"))
                .group("wood_sticks")
                .id("nekojs:test_sticks");
        stable.smelting("minecraft:glass", "minecraft:sand", 0.25f, 150)
                .id("nekojs:test_glass");
        JsonObject customJson = new JsonObject();
        customJson.addProperty("custom_flag", true);
        stable.custom("nekojs:test_machine", new RecipeJsonValue(customJson))
                .id("nekojs:test_custom");

        assertEquals(3, stable.count());
        assertTrue(stable.exists("nekojs:test_sticks"));
        assertTrue(stable.ids().containsAll(Set.of("nekojs:test_sticks", "nekojs:test_glass", "nekojs:test_custom")));
        assertTrue(stable.getJson("nekojs:test_sticks").contains("\"group\":\"wood_sticks\""));
        assertTrue(stable.dump().contains("nekojs:test_custom"));

        int replaced = stable.replaceInput(
                Map.of("id", "nekojs:test_sticks"),
                "minecraft:oak_planks",
                "minecraft:spruce_planks");
        assertEquals(1, replaced);
        assertTrue(stable.getJson("nekojs:test_sticks").contains("spruce_planks"));

        List<String> visited = new ArrayList<>();
        int modified = stable.modify(Map.of("id", "nekojs:test_sticks"), entry -> {
            visited.add(entry.id() + "|" + entry.type() + "|" + entry.group());
            entry.group("spruce_sticks");
        });
        assertEquals(1, modified);
        assertEquals(List.of("nekojs:test_sticks|minecraft:crafting_shaped|wood_sticks"), visited);
        assertTrue(stable.getJson("nekojs:test_sticks").contains("\"group\":\"spruce_sticks\""));

        int removedByFilter = stable.remove(Map.of("id", "nekojs:test_glass"));
        assertEquals(1, removedByFilter);
        assertFalse(stable.exists("nekojs:test_glass"));

        int removedByIdFilter = stable.remove("nekojs:test_sticks");
        assertEquals(1, removedByIdFilter);
        assertFalse(stable.exists("nekojs:test_sticks"));
        assertEquals(1, stable.count());
    }

    @Test
    void stableRecipeProjectionHandlesWildcardsEmptyReplacementAndEntryStageCleanup() throws Exception {
        try (var metadata = IsolatedNativeLoaderMetadata.open()) {
            SharedConstants.tryDetectVersion();
            Bootstrap.bootStrap();
        }
        var registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
//? if >=26 {
        var defaultComponents = net.minecraft.core.component.DataComponentMap.builder()
                .set(net.minecraft.core.component.DataComponents.MAX_STACK_SIZE, 64)
                .build();
        BuiltInRegistries.ITEM.listElements().forEach(holder -> {
            if (!holder.areComponentsBound()) {
                holder.bindComponents(defaultComponents);
            }
        });
//?}
        var rawEvent = new RecipeEventJS(new HashMap<>(), registries);
        StableRecipeEvent stable = new StableRecipeEventProjection(rawEvent);

        stable.shaped("4x minecraft:stick", List.of("P", "P"), Map.of("P", "minecraft:oak_planks"))
                .stage("early_age")
                .id("nekojs:test_staged_sticks");
        stable.smelting("minecraft:glass", "minecraft:sand", 0.25f, 150)
                .id("nekojs:test_glass_keep");

        var stagedId = NekoId.resource("nekojs", "test_staged_sticks");
        assertNotNull(InlineRecipeStageRegistry.current().get(stagedId),
                "Inline stage gate must be registered for staged recipe");

        assertEquals(0, stable.remove(Map.of("not", Map.of("id", "*"))),
                "remove({not: {id: '*'}}) must match nothing");
        assertEquals(2, stable.count());

        String beforeReplace = stable.getJson("nekojs:test_staged_sticks");
        assertThrows(IllegalArgumentException.class,
                () -> stable.replaceInput(
                        Map.of("id", "nekojs:test_staged_sticks"),
                        "minecraft:oak_planks",
                        "@missing_mod_nekojs_test"),
                "replaceInput must fail fast when replacement resolves to an empty ingredient");
        assertEquals(beforeReplace, stable.getJson("nekojs:test_staged_sticks"),
                "Failed replaceInput must not mutate matching recipe JSON");

        int visited = stable.forEach(Map.of("id", "nekojs:test_staged_sticks"), entry -> entry.remove());
        assertEquals(1, visited);
        assertFalse(stable.exists("nekojs:test_staged_sticks"));
        assertNull(InlineRecipeStageRegistry.current().get(stagedId),
                "StableRecipeEntry.remove() must also remove the recipe's inline stage gate");

        assertEquals(1, stable.remove("*"), "remove('*') must match all remaining recipes");
        assertEquals(0, stable.count());
    }

    @Test
    void stableCommandBridgeInstallsLiveDispatcherCommandsWithOptionalGreedyArgs() throws Exception {
        try (var metadata = IsolatedNativeLoaderMetadata.open()) {
            SharedConstants.tryDetectVersion();
            Bootstrap.bootStrap();
        }
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        var event = new StableCommandRegistrationEvent("ALL", StableCommandBridge.serverRegistrar(dispatcher));

        List<String> captured = new ArrayList<>();
        event.register("neko_echo", ctx -> {
            captured.add(ctx.args());
            return ctx.args().isEmpty() ? 1 : 2;
        });

        CommandSourceStack source = allocateCommandSource(0);
        assertEquals(1, dispatcher.execute("neko_echo", source));
        assertEquals(2, dispatcher.execute("neko_echo hello world", source));
        assertEquals(List.of("", "hello world"), captured);
    }

    @Test
    void stableCommandBridgeEnforcesPermissionUpgradeAndDeactivatesStaleSlotsOnReset() throws Exception {
        try (var metadata = IsolatedNativeLoaderMetadata.open()) {
            SharedConstants.tryDetectVersion();
            Bootstrap.bootStrap();
        }
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        var event = new StableCommandRegistrationEvent("ALL", StableCommandBridge.serverRegistrar(dispatcher));
        CommandSourceStack perm0 = allocateCommandSource(0);
        CommandSourceStack perm4 = allocateCommandSource(4);

        event.register("neko_guarded", 0, ctx -> 10);
        assertEquals(10, dispatcher.execute("neko_guarded", perm0));

        // Escalate the same command on the same dispatcher from perm 0 to perm 4.
        event.register("neko_guarded", 4, ctx -> 40);
        assertThrows(CommandSyntaxException.class, () -> dispatcher.execute("neko_guarded", perm0),
                "Low-permission source must be rejected immediately after permission upgrade");
        assertEquals(40, dispatcher.execute("neko_guarded", perm4));

        // Start a new registration round: only re-register neko_keep, leaving neko_guarded stale.
        event.register("neko_keep", 0, ctx -> 7);
        StableCommandBridge.deactivateDispatcher(dispatcher);
        event.register("neko_keep", 0, ctx -> 8);

        assertEquals(8, dispatcher.execute("neko_keep", perm0));
        assertThrows(CommandSyntaxException.class, () -> dispatcher.execute("neko_guarded", perm4),
                "Unregistered command from previous round must be deactivated after reset");
    }

    @Test
    void commandInvocationRestoresScriptIdentityAndCallbackGateOnFailure() {
        var dispatcher = new CommandDispatcher<>();
        try (Context script = Context.newBuilder("js").build()) {
            ScriptContextRegistry.bind(script, ScriptType.SERVER);
            try {
                StableCommandBridge.Slot slot;
                script.enter();
                try {
                    ScriptContextRegistry.switchCurrentScriptId(script, "command.js");
                    slot = StableCommandBridge.acquireServerSlot(dispatcher, "owned", 0, ctx -> {
                        assertTrue(ScriptLifecycleGate.isInCallback());
                        assertEquals("command.js", ScriptContextRegistry.currentScriptId());
                        throw new IllegalArgumentException("Command failed");
                    });
                } finally {
                    script.leave();
                }
                ScriptContextRegistry.switchCurrentScriptId(script, "caller.js");
                assertThrows(IllegalArgumentException.class, () -> slot.execute(null));
                assertFalse(ScriptLifecycleGate.isInCallback());
                assertNull(ScriptContextRegistry.currentContext());
                assertEquals("caller.js", ScriptContextRegistry.currentScriptIdOf(script));
                ScriptContextRegistry.closeScope(script, "command.js");
                assertFalse(slot.isActive());
                assertEquals(0, slot.execute(null));
            } finally {
                ScriptContextRegistry.unbind(script);
            }
        }
    }

    @Test
    void queuedCommandCleanupCannotRemoveSameNameReplacement() {
        var dispatcher = new CommandDispatcher<>();
        var host = StableCommandBridge.acquireServerSlot(dispatcher, "same", 0, ctx -> 1);
        StableCommandBridge.Slot client;
        try (Context script = Context.newBuilder("js").build()) {
            ScriptContextRegistry.bind(script, ScriptType.CLIENT);
            script.enter();
            try {
                ScriptContextRegistry.switchCurrentScriptId(script, "entry.js");
                StableCommandBridge.acquireServerSlot(dispatcher, "same", 0, ctx -> -1);
                assertEquals(1, host.execute(null), "A client script cannot replace a server command");
                client = StableCommandBridge.acquireClientSlot(dispatcher, "same", 0, ctx -> 2);
                // Cleanup runs in reverse order, so the old slot cleanup is already queued.
                ScriptOwner.capture(ScriptType.CLIENT, script).scope().onClose(() -> {
                    assertEquals(0, client.execute(null));
                    assertNull(StableCommandBridge.acquireClientSlot(dispatcher, "same", 3, ctx -> 3));
                });
                ScriptContextRegistry.closeScope(script, "entry.js");
                assertEquals(3, client.permissionLevel());
                assertEquals(3, client.execute(null));
            } finally {
                script.leave();
                ScriptContextRegistry.unbind(script);
            }
        }
        assertFalse(client.isActive());
        assertEquals(0, client.execute(null));
        assertEquals(1, host.execute(null));
    }

    @Test
    void stableCommandsDeactivateByScriptAndDomainAcrossRepeatedRebuilds() throws Exception {
        try (var metadata = IsolatedNativeLoaderMetadata.open()) {
            SharedConstants.tryDetectVersion();
            Bootstrap.bootStrap();
        }
        CommandDispatcher<CommandSourceStack> serverDispatcher = new CommandDispatcher<>();
        CommandDispatcher<CommandSourceStack> clientDispatcher = new CommandDispatcher<>();
        var serverRegistrar = StableCommandBridge.serverRegistrar(serverDispatcher);
        var clientRegistrar = StableCommandBridge.clientRegistrar(clientDispatcher);
        CommandSourceStack source = allocateCommandSource(0);
        try (Context scriptA = Context.newBuilder("js").allowAllAccess(true).build();
             Context scriptB = Context.newBuilder("js").allowAllAccess(true).build();
             Context clientScript = Context.newBuilder("js").allowAllAccess(true).build()) {
            ScriptContextRegistry.bind(scriptA, ScriptType.SERVER);
            ScriptContextRegistry.bind(scriptB, ScriptType.SERVER);
            ScriptContextRegistry.bind(clientScript, ScriptType.CLIENT);
            try {
                scriptA.enter();
                try {
                    ScriptContextRegistry.switchCurrentScriptId(scriptA, "shared-entry-id");
                    serverRegistrar.register("owned_a", 0, context -> 11);
                } finally {
                    scriptA.leave();
                }
                scriptB.enter();
                try {
                    ScriptContextRegistry.switchCurrentScriptId(scriptB, "pack-b:server_scripts/b.js");
                    serverRegistrar.register("owned_b", 0, context -> 22);
                } finally {
                    scriptB.leave();
                }
                clientScript.enter();
                try {
                    ScriptContextRegistry.switchCurrentScriptId(clientScript, "shared-entry-id");
                    clientRegistrar.register("owned_client", 0, context -> 33);
                } finally {
                    clientScript.leave();
                }

                StableCommandBridge.deactivateScript(ScriptType.SERVER, "shared-entry-id");
                assertThrows(CommandSyntaxException.class, () -> serverDispatcher.execute("owned_a", source),
                        "Reloading script A must deactivate only its command");
                assertEquals(22, serverDispatcher.execute("owned_b", source),
                        "Reloading script A must preserve script B's command");
                assertEquals(33, clientDispatcher.execute("owned_client", source),
                        "Server script cleanup must not deactivate client commands");

                StableCommandBridge.deactivateScript(ScriptType.CLIENT, "shared-entry-id");
                assertThrows(CommandSyntaxException.class, () -> clientDispatcher.execute("owned_client", source));

                for (int i = 0; i < 100; i++) {
                    String id = "pack-b:server_scripts/cycle-" + i + ".js";
                    int result = i;
                    scriptB.enter();
                    try {
                        ScriptContextRegistry.switchCurrentScriptId(scriptB, id);
                        serverRegistrar.register("cycled", 0, context -> result);
                    } finally {
                        ScriptContextRegistry.restoreCurrentScriptId(scriptB, "pack-b:server_scripts/b.js");
                        scriptB.leave();
                    }
                    assertEquals(result, serverDispatcher.execute("cycled", source));
                    StableCommandBridge.deactivateScript(ScriptType.SERVER, id);
                    assertThrows(CommandSyntaxException.class, () -> serverDispatcher.execute("cycled", source));
                }
            } finally {
                ScriptContextRegistry.unbind(scriptA);
                ScriptContextRegistry.unbind(scriptB);
                ScriptContextRegistry.unbind(clientScript);
            }
        }
    }

    private static CommandSourceStack allocateCommandSource(int permissionLevel) throws Exception {
        var unsafeField = Unsafe.class.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        CommandSourceStack source = (CommandSourceStack) ((Unsafe) unsafeField.get(null))
                .allocateInstance(CommandSourceStack.class);
//? if >=26 {
        var permField = CommandSourceStack.class.getDeclaredField("permissions");
        permField.setAccessible(true);
        permField.set(source, permissionLevel >= 4
                ? net.minecraft.server.permissions.PermissionSet.ALL_PERMISSIONS
                : net.minecraft.server.permissions.PermissionSet.NO_PERMISSIONS);
//?} else {
        /*var permField = CommandSourceStack.class.getDeclaredField("permissionLevel");
        permField.setAccessible(true);
        permField.setInt(source, permissionLevel);
*///?}
        return source;
    }

    private static MinecraftServer nativeServer(int tick) throws Exception {
        // The allocated server only needs its tick count and owner thread for event delivery.
        try (var metadata = IsolatedNativeLoaderMetadata.open()) {
            var unsafeField = Unsafe.class.getDeclaredField("theUnsafe");
            unsafeField.setAccessible(true);
            var server = (DedicatedServer) ((Unsafe) unsafeField.get(null)).allocateInstance(DedicatedServer.class);
            var thread = MinecraftServer.class.getDeclaredField("serverThread");
            thread.setAccessible(true);
            thread.set(server, Thread.currentThread());
            setNativeTick(server, tick);
            return server;
        }
    }

    private static void setNativeTick(MinecraftServer server, int tick) throws Exception {
        var field = MinecraftServer.class.getDeclaredField("tickCount");
        field.setAccessible(true);
        field.setInt(server, tick);
    }
}
