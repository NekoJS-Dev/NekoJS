package com.tkisor.nekujs;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.event.EventGroupRegistry;
import com.tkisor.nekojs.core.api.ModuleEventGroupProxy;
import com.tkisor.nekojs.script.ScriptContextRegistry;
import dev.latvian.mods.kubejs.event.EventGroup;
import dev.latvian.mods.kubejs.event.EventHandler;
import dev.latvian.mods.kubejs.event.KubeEvent;
import graal.graalvm.polyglot.Context;
import net.minecraft.server.level.ServerPlayer;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/// Checks the shipping facade against unmodified KubeJS Additions event definitions.
@Tag("fixtures")
class FixtureEventMetadataTest {
    @Test
    void originalPayloadTypesReachTheNativeBusAndGuestCallback() throws Exception {
        Path jar = Path.of(System.getProperty("nekujs.fixtures.dir"))
                .resolve("kubejsadditions-neoforge-1.21.1-6.0.0.jar");
        try (var loader = new URLClassLoader(new URL[]{jar.toUri().toURL()}, getClass().getClassLoader())) {
            Class<?> definitions = Class.forName("pie.ilikepiefoo.events.AdditionalEvents", true, loader);
            assertSame(loader, definitions.getClassLoader());
            assertEquals(jar.toUri().toURL(), definitions.getProtectionDomain().getCodeSource().getLocation());
            EventGroup common = (EventGroup) definitions.getField("GROUP").get(null);
            EventGroup arch = (EventGroup) definitions.getField("ARCH_EVENTS").get(null);
            var registry = new EventGroupRegistry.Impl().scopedTo("nekujs");
            common.register(registry, false);
            arch.register(registry, false);
            Class<?> registryPayload = Class.forName("pie.ilikepiefoo.events.custom.ArchEventRegisterEventJS", false, loader);
            Class<?> respawnPayload = Class.forName("pie.ilikepiefoo.events.PlayerRespawnEventJS", false, loader);
            var nativeCommon = registry.view().get("nekujs:CommonAddedEvents");
            var publishedCommon = registry.moduleGroups().stream()
                    .filter(group -> group.group().name().equals("CommonAddedEvents")).findFirst().orElseThrow();
            var publishedArch = registry.moduleGroups().stream()
                    .filter(group -> group.group().name().equals("ArchEvents")).findFirst().orElseThrow();
            assertEquals("nekojs:event/versioned/nekujs", publishedArch.moduleId());
            assertEquals(publishedArch.moduleId(), publishedCommon.moduleId());
            assertTrue(publishedArch.supports("registry", ScriptType.STARTUP));
            assertTrue(publishedCommon.supports("playerRespawn", ScriptType.SERVER));
            assertSame(registryPayload, publishedArch.group().getBusHolder("registry").getBus(ScriptType.STARTUP).eventType());
            assertSame(respawnPayload, nativeCommon.getBusHolder("playerRespawn").getBus(ScriptType.SERVER).eventType());
            assertNotNull(registryPayload.getMethod("register", String.class, Class.class, String.class));
            EventHandler respawn = (EventHandler) definitions.getField("PLAYER_RESPAWN").get(null);
            try (Context context = Context.newBuilder("js").allowAllAccess(true)
                    .option("engine.WarnInterpreterOnly", "false").build()) {
                ScriptContextRegistry.bind(context, ScriptType.SERVER);
                try {
                    var module = new ModuleEventGroupProxy(context, publishedCommon, ScriptType.SERVER);
                    assertSame(nativeCommon.getBusHolder("playerRespawn").getBus(ScriptType.SERVER), module.getMember("playerRespawn"));
                    var results = context.eval("js", """
                            CommonAddedEvents => {
                                const results = [];
                                CommonAddedEvents.playerRespawn(event => { results.push(event.causedByDeath()); });
                                return results;
                            }
                            """).execute(module);
                    KubeEvent payload = (KubeEvent) respawnPayload.getConstructor(ServerPlayer.class, boolean.class).newInstance(null, false);
                    assertTrue(respawn.post(dev.latvian.mods.kubejs.script.ScriptType.SERVER, payload).pass());
                    assertEquals(1, results.getArraySize());
                    assertTrue(results.getArrayElement(0).asBoolean());
                } finally {
                    nativeCommon.clearListeners(ScriptType.SERVER);
                    ScriptContextRegistry.unbind(context);
                }
            }
            assertFalse(respawn.hasListeners());
        }
    }
}
