package com.tkisor.nekojs.fabric.client;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.client.render.ClientRenderRegistry;
import com.tkisor.nekojs.client.render.HudRenderContextJS;
import com.tkisor.nekojs.client.render.WorldRenderContextJS;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;

/// Fabric dispatch hooks for script renderers registered through `ClientEvents.hudRender` and
/// `ClientEvents.worldRender`.
///
/// Layer mapping mirrors NeoForge's `ClientRenderEvents`:
/// - HUD `background` runs via `HudElementRegistry.addFirst` (`nekojs:hud_background`, before
///   vanilla HUD elements).
/// - HUD `normal` and `foreground` run via `HudElementRegistry.addLast` (`nekojs:hud_foreground`,
///   after vanilla HUD elements), reusing one immutable [HudRenderContextJS] instance.
/// - World `early` maps to `LevelRenderEvents.AFTER_TRANSLUCENT_TERRAIN`, `normal` to
///   `LevelRenderEvents.BEFORE_GIZMOS`, and `late` to `LevelRenderEvents.END_MAIN`.
public final class FabricClientRenderEvents {

    private static final Identifier HUD_BACKGROUND_ID =
            Identifier.fromNamespaceAndPath(NekoJS.MODID, "hud_background");
    private static final Identifier HUD_FOREGROUND_ID =
            Identifier.fromNamespaceAndPath(NekoJS.MODID, "hud_foreground");

    private FabricClientRenderEvents() {}

    /// Registers Fabric HUD and level render callbacks feeding [ClientRenderRegistry].
    public static void register() {
        HudElementRegistry.addFirst(HUD_BACKGROUND_ID, FabricClientRenderEvents::onHudBackground);
        HudElementRegistry.addLast(HUD_FOREGROUND_ID, FabricClientRenderEvents::onHudForeground);
        LevelRenderEvents.AFTER_TRANSLUCENT_TERRAIN.register(
                context -> dispatchWorld(ClientRenderRegistry.WorldLayer.EARLY, context));
        LevelRenderEvents.BEFORE_GIZMOS.register(
                context -> dispatchWorld(ClientRenderRegistry.WorldLayer.NORMAL, context));
        LevelRenderEvents.END_MAIN.register(
                context -> dispatchWorld(ClientRenderRegistry.WorldLayer.LATE, context));
    }

    private static void onHudBackground(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
        if (!ClientRenderRegistry.hasHud(ClientRenderRegistry.HudLayer.BACKGROUND)) {
            return;
        }
        ClientRenderRegistry.dispatchHud(
                ClientRenderRegistry.HudLayer.BACKGROUND,
                new HudRenderContextJS(graphics, deltaTracker.getGameTimeDeltaPartialTick(false)),
                graphics);
    }

    private static void onHudForeground(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
        boolean normal = ClientRenderRegistry.hasHud(ClientRenderRegistry.HudLayer.NORMAL);
        boolean foreground = ClientRenderRegistry.hasHud(ClientRenderRegistry.HudLayer.FOREGROUND);
        if (!normal && !foreground) {
            return;
        }
        // HudRenderContextJS is immutable for the frame: normal and foreground layers share it.
        HudRenderContextJS ctx = new HudRenderContextJS(graphics, deltaTracker.getGameTimeDeltaPartialTick(false));
        if (normal) {
            ClientRenderRegistry.dispatchHud(ClientRenderRegistry.HudLayer.NORMAL, ctx, graphics);
        }
        if (foreground) {
            ClientRenderRegistry.dispatchHud(ClientRenderRegistry.HudLayer.FOREGROUND, ctx, graphics);
        }
    }

    private static void dispatchWorld(ClientRenderRegistry.WorldLayer layer, LevelRenderContext context) {
        if (!ClientRenderRegistry.hasWorld(layer)) {
            return;
        }
        var levelState = context.levelState();
        var cameraState = levelState != null ? levelState.cameraRenderState : null;
        WorldRenderContextJS ctx = new WorldRenderContextJS(
                cameraState != null ? cameraState.pos : Vec3.ZERO,
                Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false));
        ClientRenderRegistry.dispatchWorld(layer, ctx);
    }
}
