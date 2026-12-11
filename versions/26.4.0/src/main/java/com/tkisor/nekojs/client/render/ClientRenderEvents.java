package com.tkisor.nekojs.client.render;

import com.tkisor.nekojs.NekoJS;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.PrepareRenderBuffersEvent;
import net.neoforged.neoforge.client.event.RenderHudEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/// NeoForge 26.4 dispatch hooks for script renderers.
/// Uploads `early` and `normal` world-line buffers during [PrepareRenderBuffersEvent] (outside any
/// active `RenderPass`) and executes them inside the event-provided `RenderPass` on
/// [RenderLevelStageEvent.AfterTranslucentBlocks] and [RenderLevelStageEvent.AfterWeather].
/// `late` runs on [RenderLevelStageEvent.AfterLevel] (after all world passes finish).
@EventBusSubscriber(modid = NekoJS.MODID, value = Dist.CLIENT)
public class ClientRenderEvents {

    private static WorldRenderPlatform.PreparedBatch earlyBatch;
    private static WorldRenderPlatform.PreparedBatch normalBatch;

    @SubscribeEvent
    public static void onGuiPre(RenderHudEvent.Pre event) {
        if (!ClientRenderRegistry.hasHud(ClientRenderRegistry.HudLayer.BACKGROUND)) {
            return;
        }
        ClientRenderRegistry.dispatchHud(
                ClientRenderRegistry.HudLayer.BACKGROUND,
                new HudRenderContextJS(event.getGuiGraphics(), partialTick()),
                event.getGuiGraphics());
    }

    @SubscribeEvent
    public static void onGuiPost(RenderHudEvent.Post event) {
        boolean normal = ClientRenderRegistry.hasHud(ClientRenderRegistry.HudLayer.NORMAL);
        boolean foreground = ClientRenderRegistry.hasHud(ClientRenderRegistry.HudLayer.FOREGROUND);
        if (!normal && !foreground) {
            return;
        }
        HudRenderContextJS ctx = new HudRenderContextJS(event.getGuiGraphics(), partialTick());
        if (normal) {
            ClientRenderRegistry.dispatchHud(ClientRenderRegistry.HudLayer.NORMAL, ctx, event.getGuiGraphics());
        }
        if (foreground) {
            ClientRenderRegistry.dispatchHud(ClientRenderRegistry.HudLayer.FOREGROUND, ctx, event.getGuiGraphics());
        }
    }

    @SubscribeEvent
    public static void onPrepareRenderBuffers(PrepareRenderBuffersEvent event) {
        closePendingBatches();
        LevelRenderState levelState = event.getLevelRenderState();
        if (ClientRenderRegistry.hasWorld(ClientRenderRegistry.WorldLayer.EARLY)) {
            earlyBatch = WorldRenderPlatform.prepareBatch(
                    () -> dispatchWorld(ClientRenderRegistry.WorldLayer.EARLY, levelState));
        }
        if (ClientRenderRegistry.hasWorld(ClientRenderRegistry.WorldLayer.NORMAL)) {
            normalBatch = WorldRenderPlatform.prepareBatch(
                    () -> dispatchWorld(ClientRenderRegistry.WorldLayer.NORMAL, levelState));
        }
    }

    @SubscribeEvent
    public static void onAfterTranslucentBlocks(RenderLevelStageEvent.AfterTranslucentBlocks event) {
        if (earlyBatch == null) {
            return;
        }
        try (var batch = earlyBatch) {
            earlyBatch = null;
            batch.drawInto(event.getRenderPass());
        }
    }

    @SubscribeEvent
    public static void onAfterWeather(RenderLevelStageEvent.AfterWeather event) {
        if (normalBatch == null) {
            return;
        }
        try (var batch = normalBatch) {
            normalBatch = null;
            batch.drawInto(event.getRenderPass());
        }
    }

    @SubscribeEvent
    public static void onAfterLevel(RenderLevelStageEvent.AfterLevel event) {
        // Flush any pre-uploaded batches skipped when improved transparency (OIT) bypasses classic stages.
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
        dispatchWorld(ClientRenderRegistry.WorldLayer.LATE, event.getLevelRenderState());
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

    private static void dispatchWorld(ClientRenderRegistry.WorldLayer layer, LevelRenderState levelState) {
        if (!ClientRenderRegistry.hasWorld(layer)) {
            return;
        }
        var cameraState = levelState != null ? levelState.cameraRenderState : null;
        WorldRenderContextJS ctx = new WorldRenderContextJS(
                cameraState != null ? cameraState.pos : Vec3.ZERO,
                Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false));
        ClientRenderRegistry.dispatchWorld(layer, ctx);
    }

    private static float partialTick() {
        return Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false);
    }
}
