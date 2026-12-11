package com.tkisor.nekojs.fabric.event;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.event.Event;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.resources.Identifier;

/// Fabric 26.4 client event signature hooks where [GuiGraphicsExtractor] carries cursor and partialTick.
final class FabricClientHooks {

    @FunctionalInterface
    interface HudCallback {
        void onHud(GuiGraphicsExtractor graphics, float partialTick);
    }

    @FunctionalInterface
    interface ScreenCallback {
        void onScreen(Screen screen, GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick);
    }

    private FabricClientHooks() {}

    static void registerScreenExtract(Event<ScreenEvents.AfterExtract> extracts, ScreenCallback callback) {
        extracts.register((screen, graphics) ->
                callback.onScreen(screen, graphics, graphics.mouseX(), graphics.mouseY(), graphics.partialTicks()));
    }

    static void attachHudAfterBossBar(Identifier id, HudCallback callback) {
        HudElementRegistry.attachElementAfter(
                VanillaHudElements.BOSS_BAR, id,
                graphics -> callback.onHud(graphics, graphics.partialTicks()));
    }

    static CommandBuildContext commandBuildContext(ClientPacketListener listener) {
        return CommandBuildContext.simple(listener.enabledFeatures());
    }
}
