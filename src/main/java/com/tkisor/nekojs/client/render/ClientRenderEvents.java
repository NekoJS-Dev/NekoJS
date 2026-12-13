// Keep 26.x rendering behavior in sync with the 1.21.1 counterpart.
//? if neoforge {
package com.tkisor.nekojs.client.render;

import com.tkisor.nekojs.NekoJS;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.minecraft.world.phys.Vec3;

/// Draws the HUD background before vanilla, then normal and foreground layers
/// after vanilla, in ascending priority order within each layer. World layers run after
/// translucent blocks (`early`), weather (`normal`) and the level (`late`).
@EventBusSubscriber(modid = NekoJS.MODID, value = Dist.CLIENT)
public class ClientRenderEvents {

    @SubscribeEvent
    public static void onGuiPre(RenderGuiEvent.Pre event) {
        if (!ClientRenderRegistry.hasHud(ClientRenderRegistry.HudLayer.BACKGROUND)) {
            return;
        }
        ClientRenderRegistry.dispatchHud(
                ClientRenderRegistry.HudLayer.BACKGROUND,
                new HudRenderContextJS(event.getGuiGraphics(), partialTickOf(event)),
                event.getGuiGraphics());
    }

    @SubscribeEvent
    public static void onGuiPost(RenderGuiEvent.Post event) {
        boolean normal = ClientRenderRegistry.hasHud(ClientRenderRegistry.HudLayer.NORMAL);
        boolean foreground = ClientRenderRegistry.hasHud(ClientRenderRegistry.HudLayer.FOREGROUND);
        if (!normal && !foreground) {
            return;
        }
        // ctx is immutable: the normal and foreground layers reuse the same instance
        HudRenderContextJS ctx = new HudRenderContextJS(event.getGuiGraphics(), partialTickOf(event));
        if (normal) {
            ClientRenderRegistry.dispatchHud(ClientRenderRegistry.HudLayer.NORMAL, ctx, event.getGuiGraphics());
        }
        if (foreground) {
            ClientRenderRegistry.dispatchHud(ClientRenderRegistry.HudLayer.FOREGROUND, ctx, event.getGuiGraphics());
        }
    }

    @SubscribeEvent
    public static void onAfterTranslucentBlocks(RenderLevelStageEvent.AfterTranslucentBlocks event) {
        dispatchWorld(ClientRenderRegistry.WorldLayer.EARLY, event);
    }

    @SubscribeEvent
    public static void onAfterWeather(RenderLevelStageEvent.AfterWeather event) {
        dispatchWorld(ClientRenderRegistry.WorldLayer.NORMAL, event);
    }

    @SubscribeEvent
    public static void onAfterLevel(RenderLevelStageEvent.AfterLevel event) {
        dispatchWorld(ClientRenderRegistry.WorldLayer.LATE, event);
    }

    private static void dispatchWorld(ClientRenderRegistry.WorldLayer layer, RenderLevelStageEvent event) {
        if (!ClientRenderRegistry.hasWorld(layer)) {
            return;
        }
        var cameraState = event.getLevelRenderState().cameraRenderState;
        WorldRenderContextJS ctx = new WorldRenderContextJS(
                cameraState != null ? cameraState.pos : Vec3.ZERO,
                Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false));
        ClientRenderRegistry.dispatchWorld(layer, ctx);
    }

    private static float partialTickOf(RenderGuiEvent event) {
        return event.getPartialTick().getGameTimeDeltaPartialTick(false);
    }
}
//?}
