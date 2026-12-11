package com.tkisor.nekojs.fabric.client;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.client.render.ClientRenderRegistry;
import com.tkisor.nekojs.client.render.HudRenderContextJS;
import com.tkisor.nekojs.client.render.WorldRenderContextJS;
import com.tkisor.nekojs.client.render.WorldRenderPlatform;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.level.AbstractLevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;

/// Fabric 26.4 dispatch hooks for script renderers registered through `ClientEvents.hudRender` and
/// `ClientEvents.worldRender`.
/// Uploads `early` and `normal` world-line buffers on [LevelRenderEvents#BEFORE_RENDER_PASS]
/// (outside any active `RenderPass`), draws them into the active `RenderPass` on
/// [LevelRenderEvents#AFTER_TRANSLUCENT_TERRAIN] and [LevelRenderEvents#END_MAIN], and runs `late`
/// on [LevelRenderEvents#AFTER_RENDER_PASS] after the main pass completes.
public final class FabricClientRenderEvents {

    private static final Identifier HUD_BACKGROUND_ID =
            Identifier.fromNamespaceAndPath(NekoJS.MODID, "hud_background");
    private static final Identifier HUD_FOREGROUND_ID =
            Identifier.fromNamespaceAndPath(NekoJS.MODID, "hud_foreground");

    private static WorldRenderPlatform.PreparedBatch earlyBatch;
    private static WorldRenderPlatform.PreparedBatch normalBatch;

    private FabricClientRenderEvents() {}

    /// Registers Fabric HUD and level render callbacks feeding [ClientRenderRegistry].
    public static void register() {
        HudElementRegistry.addFirst(HUD_BACKGROUND_ID, FabricClientRenderEvents::onHudBackground);
        HudElementRegistry.addLast(HUD_FOREGROUND_ID, FabricClientRenderEvents::onHudForeground);
        LevelRenderEvents.BEFORE_RENDER_PASS.register(context -> {
            closePendingBatches();
            if (ClientRenderRegistry.hasWorld(ClientRenderRegistry.WorldLayer.EARLY)) {
                earlyBatch = WorldRenderPlatform.prepareBatch(
                        () -> dispatchWorld(ClientRenderRegistry.WorldLayer.EARLY, context));
            }
            if (ClientRenderRegistry.hasWorld(ClientRenderRegistry.WorldLayer.NORMAL)) {
                normalBatch = WorldRenderPlatform.prepareBatch(
                        () -> dispatchWorld(ClientRenderRegistry.WorldLayer.NORMAL, context));
            }
        });
        LevelRenderEvents.AFTER_TRANSLUCENT_TERRAIN.register(context -> {
            if (earlyBatch == null) {
                return;
            }
            try (var batch = earlyBatch) {
                earlyBatch = null;
                batch.drawInto(context.renderPass());
            }
        });
        LevelRenderEvents.END_MAIN.register(context -> {
            if (normalBatch == null) {
                return;
            }
            try (var batch = normalBatch) {
                normalBatch = null;
                batch.drawInto(context.renderPass());
            }
        });
        LevelRenderEvents.AFTER_RENDER_PASS.register(context -> {
            if (earlyBatch != null) {
                try (var batch = earlyBatch) {
                    earlyBatch = null;
                    batch.drawStandalone();
                }
            }
            if (normalBatch != null) {
                try (var batch = normalBatch) {
                    normalBatch = null;
                    batch.drawStandalone();
                }
            }
            dispatchWorld(ClientRenderRegistry.WorldLayer.LATE, context);
        });
    }

    private static void closePendingBatches() {
        if (earlyBatch != null) {
            earlyBatch.close();
            earlyBatch = null;
        }
        if (normalBatch != null) {
            normalBatch.close();
            normalBatch = null;
        }
    }

    private static void onHudBackground(GuiGraphicsExtractor graphics) {
        if (!ClientRenderRegistry.hasHud(ClientRenderRegistry.HudLayer.BACKGROUND)) {
            return;
        }
        ClientRenderRegistry.dispatchHud(
                ClientRenderRegistry.HudLayer.BACKGROUND,
                new HudRenderContextJS(graphics, graphics.partialTicks()),
                graphics);
    }

    private static void onHudForeground(GuiGraphicsExtractor graphics) {
        boolean normal = ClientRenderRegistry.hasHud(ClientRenderRegistry.HudLayer.NORMAL);
        boolean foreground = ClientRenderRegistry.hasHud(ClientRenderRegistry.HudLayer.FOREGROUND);
        if (!normal && !foreground) {
            return;
        }
        // HudRenderContextJS is immutable for the frame: normal and foreground layers share it.
        HudRenderContextJS ctx = new HudRenderContextJS(graphics, graphics.partialTicks());
        if (normal) {
            ClientRenderRegistry.dispatchHud(ClientRenderRegistry.HudLayer.NORMAL, ctx, graphics);
        }
        if (foreground) {
            ClientRenderRegistry.dispatchHud(ClientRenderRegistry.HudLayer.FOREGROUND, ctx, graphics);
        }
    }

    private static void dispatchWorld(ClientRenderRegistry.WorldLayer layer, AbstractLevelRenderContext context) {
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
