package com.tkisor.nekojs.client.ui;

import com.mojang.blaze3d.platform.cursor.CursorTypes;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.Optional;

/// Version-specific GUI rendering, font styling, item lookup, and cursor helpers for 26.x nodes.
/// Overridden for 1.21.1 under `versions/1.21.1/src/main/java`.
final class UiPlatform {

    private UiPlatform() { }

    static Style withFont(Identifier fontId) {
        return Style.EMPTY.withFont(new FontDescription.Resource(fontId));
    }

    static int guiScale(Minecraft minecraft) {
        return minecraft.getWindow() == null ? 1 : Math.max(1, minecraft.getWindow().getGuiScale());
    }

    static Optional<Item> findItem(Identifier id) {
        return BuiltInRegistries.ITEM.get(id).map(Holder::value);
    }

    static void pushPose(GuiGraphicsExtractor graphics) {
        graphics.pose().pushMatrix();
    }

    static void translate(GuiGraphicsExtractor graphics, float x, float y) {
        graphics.pose().translate(x, y);
    }

    static void scale(GuiGraphicsExtractor graphics, float x, float y) {
        graphics.pose().scale(x, y);
    }

    static void popPose(GuiGraphicsExtractor graphics) {
        graphics.pose().popMatrix();
    }

    static void enableScissor(GuiGraphicsExtractor graphics, int minX, int minY, int maxX, int maxY) {
        graphics.enableScissor(minX, minY, maxX, maxY);
    }

    static void drawText(GuiGraphicsExtractor graphics, Font font, String text, int x, int y, int color, boolean shadow) {
        graphics.text(font, text, x, y, color, shadow);
    }

    static void drawText(GuiGraphicsExtractor graphics, Font font, Component text, int x, int y, int color, boolean shadow) {
        graphics.text(font, text, x, y, color, shadow);
    }

    static void drawCenteredText(GuiGraphicsExtractor graphics, Font font, String text, int centerX, int y, int color) {
        graphics.centeredText(font, text, centerX, y, color);
    }

    static void drawOutline(GuiGraphicsExtractor graphics, int x, int y, int width, int height, int color) {
        graphics.outline(x, y, width, height, color);
    }

    static void blitTexture(GuiGraphicsExtractor graphics, Identifier texture, int x, int y, int width, int height,
                            float sourceX, float sourceY, int sourceWidth, int sourceHeight,
                            int textureWidth, int textureHeight, int argb) {
        graphics.blit(RenderPipelines.GUI_TEXTURED, texture, x, y, sourceX, sourceY, width, height,
                sourceWidth, sourceHeight, textureWidth, textureHeight, argb);
    }

    static void drawItem(GuiGraphicsExtractor graphics, Font font, ItemStack stack, int x, int y) {
        graphics.item(stack, x, y);
        graphics.itemDecorations(font, stack, x, y);
    }

    static void showTooltip(GuiGraphicsExtractor graphics, Font font, Component text, int mouseX, int mouseY) {
        graphics.setTooltipForNextFrame(font, text, mouseX, mouseY);
    }

    static void showItemTooltip(GuiGraphicsExtractor graphics, Font font, ItemStack stack, int mouseX, int mouseY) {
        graphics.setTooltipForNextFrame(font, stack, mouseX, mouseY);
    }

    static void requestResizeCursor(GuiGraphicsExtractor graphics, String edge) {
        // Minecraft owns these cursor handles and resets the request each frame, including after close.
        graphics.requestCursor(switch (edge) {
            case "e", "w" -> CursorTypes.RESIZE_EW;
            case "n", "s" -> CursorTypes.RESIZE_NS;
            default -> CursorTypes.RESIZE_ALL;
        });
    }
}
