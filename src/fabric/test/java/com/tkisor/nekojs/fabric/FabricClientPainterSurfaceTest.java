package com.tkisor.nekojs.fabric;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.event.EventBusJS;
import com.tkisor.nekojs.api.event.EventGroup;
import com.tkisor.nekojs.fabric.event.FabricClientEventBindings;
import com.tkisor.nekojs.wrapper.client.PainterJS;
import com.tkisor.nekojs.wrapper.client.ScreenRenderEventJS;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Fabric Painter surface and adapter source trace for the 26.x client nodes. */
class FabricClientPainterSurfaceTest {
    @Test
    void painterEventsAreClientOnlyAndCarryTheSharedPayloads() {
        EventGroup group = FabricClientEventBindings.CLIENT_EVENTS;
        EventBusJS<?, ?> hud = group.getBusHolder("hud").getBus(ScriptType.CLIENT);
        EventBusJS<?, ?> screen = group.getBusHolder("screenRender").getBus(ScriptType.CLIENT);

        assertEquals(PainterJS.class, hud.eventType());
        assertEquals(ScreenRenderEventJS.class, screen.eventType());
        assertEquals(ScriptType.CLIENT, hud.scriptType());
        assertEquals(ScriptType.CLIENT, screen.scriptType());
    }

    @Test
    void painterAdapterUsesNativeFabricRenderCallbacks() throws Exception {
        Path root = Path.of("src/fabric/java/com/tkisor/nekojs/fabric/event/FabricClientEventBindings.java");
        Path repoRoot = Files.exists(root) ? Path.of(".") : Path.of("../..");
        String bindings = Files.readString(
                repoRoot.resolve("src/fabric/java/com/tkisor/nekojs/fabric/event/FabricClientEventBindings.java"));
        String sharedHooks = Files.readString(
                repoRoot.resolve("src/fabric/java/com/tkisor/nekojs/fabric/event/FabricClientHooks.java"));
        String hooks264 = Files.readString(
                repoRoot.resolve("versions/26.4.0-fabric/src/main/java/com/tkisor/nekojs/fabric/event/FabricClientHooks.java"));

        assertTrue(bindings.contains("FabricClientHooks.attachHudAfterBossBar("),
                "HUD Painter must delegate HUD layer attachment through FabricClientHooks");
        assertTrue(sharedHooks.contains("HudElementRegistry.attachElementAfter"),
                "HUD Painter (26.1-26.3) must be mounted through Fabric's real HUD layer API");
        assertTrue(hooks264.contains("HudElementRegistry.attachElementAfter"),
                "HUD Painter (26.4) must be mounted through Fabric's real HUD layer API");
        assertTrue(bindings.contains("ScreenEvents.AFTER_INIT"),
                "screen Painter must be mounted through Fabric screen lifecycle");
        assertTrue(bindings.contains("ScreenEvents.afterExtract"),
                "screen Painter must run after native screen extraction");
        assertTrue(bindings.contains("new PainterJS(graphics"),
                "native graphics must be wrapped instead of silently ignored");
    }
}
