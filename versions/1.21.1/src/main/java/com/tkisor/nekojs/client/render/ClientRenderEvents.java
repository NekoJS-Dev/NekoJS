package com.tkisor.nekojs.client.render;

import com.tkisor.nekojs.NekoJS;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/// Dispatches render callbacks for Minecraft 1.21.1. HUD `background` runs before the vanilla
/// HUD, then `normal` and `foreground` run after it, in that order.
///
/// World layers `early`, `normal` and `late` run after translucent blocks, weather and level
/// rendering, respectively. Camera position and partial tick come from the stage event.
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
        // ctx is immutable: the normal and foreground layers share one instance
        HudRenderContextJS ctx = new HudRenderContextJS(event.getGuiGraphics(), partialTickOf(event));
        if (normal) {
            ClientRenderRegistry.dispatchHud(ClientRenderRegistry.HudLayer.NORMAL, ctx, event.getGuiGraphics());
        }
        if (foreground) {
            ClientRenderRegistry.dispatchHud(ClientRenderRegistry.HudLayer.FOREGROUND, ctx, event.getGuiGraphics());
        }
    }

    @SubscribeEvent
    public static void onLevelRender(RenderLevelStageEvent event) {
        ClientRenderRegistry.WorldLayer layer;
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) {
            layer = ClientRenderRegistry.WorldLayer.EARLY;
        } else if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_WEATHER) {
            layer = ClientRenderRegistry.WorldLayer.NORMAL;
        } else if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_LEVEL) {
            layer = ClientRenderRegistry.WorldLayer.LATE;
        } else {
            return;
        }
        if (!ClientRenderRegistry.hasWorld(layer)) {
            return;
        }
        WorldRenderContextJS ctx = new WorldRenderContextJS(
                event.getCamera().getPosition(),
                event.getPartialTick().getGameTimeDeltaPartialTick(false));
        ClientRenderRegistry.dispatchWorld(layer, ctx);
    }

    private static float partialTickOf(RenderGuiEvent event) {
        return event.getPartialTick().getGameTimeDeltaPartialTick(false);
    }
}
