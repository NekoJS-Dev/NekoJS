package com.tkisor.nekojs.client.ui;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;

import java.util.Optional;

/// 1.21.1 override for [UiPlatform], mapping shared JSX UI operations onto 1.21.1 `GuiGraphics`,
/// `PoseStack`, `ResourceLocation`, and `BuiltInRegistries`.
final class UiPlatform {

    private UiPlatform() { }

    static Style withFont(ResourceLocation fontId) {
        return Style.EMPTY.withFont(fontId);
    }

    static int guiScale(Minecraft minecraft) {
        return minecraft.getWindow() == null ? 1 : Math.max(1, (int) Math.round(minecraft.getWindow().getGuiScale()));
    }

    static Optional<Item> findItem(ResourceLocation id) {
        return BuiltInRegistries.ITEM.getOptional(id);
    }

    static void pushPose(GuiGraphics graphics) {
        graphics.pose().pushPose();
    }

    static void translate(GuiGraphics graphics, float x, float y) {
        graphics.pose().translate(x, y, 0.0f);
    }

    static void scale(GuiGraphics graphics, float x, float y) {
        graphics.pose().scale(x, y, 1.0f);
    }

    static void popPose(GuiGraphics graphics) {
        graphics.pose().popPose();
    }

    static void enableScissor(GuiGraphics graphics, int minX, int minY, int maxX, int maxY) {
        var pose = graphics.pose().last().pose();
        Vector3f a = pose.transformPosition(new Vector3f((float) minX, (float) minY, 0.0f));
        Vector3f b = pose.transformPosition(new Vector3f((float) maxX, (float) maxY, 0.0f));
        int x0 = (int) Math.floor(Math.min(a.x, b.x));
        int y0 = (int) Math.floor(Math.min(a.y, b.y));
        int x1 = (int) Math.ceil(Math.max(a.x, b.x));
        int y1 = (int) Math.ceil(Math.max(a.y, b.y));
        graphics.enableScissor(x0, y0, x1, y1);
    }

    static void drawText(GuiGraphics graphics, Font font, String text, int x, int y, int color, boolean shadow) {
        graphics.drawString(font, text, x, y, color, shadow);
    }

    static void drawText(GuiGraphics graphics, Font font, Component text, int x, int y, int color, boolean shadow) {
        graphics.drawString(font, text, x, y, color, shadow);
    }

    static void drawCenteredText(GuiGraphics graphics, Font font, String text, int centerX, int y, int color) {
        graphics.drawCenteredString(font, text, centerX, y, color);
    }

    static void drawOutline(GuiGraphics graphics, int x, int y, int width, int height, int color) {
        graphics.renderOutline(x, y, width, height, color);
    }

    static void blitTexture(GuiGraphics graphics, ResourceLocation texture, int x, int y, int width, int height,
                            float sourceX, float sourceY, int sourceWidth, int sourceHeight,
                            int textureWidth, int textureHeight, int argb) {
        float alpha = ((argb >>> 24) & 0xFF) / 255.0f;
        float red = ((argb >>> 16) & 0xFF) / 255.0f;
        float green = ((argb >>> 8) & 0xFF) / 255.0f;
        float blue = (argb & 0xFF) / 255.0f;
        float[] previousColor = RenderSystem.getShaderColor().clone();
        boolean wasBlendEnabled = GL11.glIsEnabled(GL11.GL_BLEND);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        graphics.setColor(red, green, blue, alpha);
        try {
            graphics.blit(texture, x, y, width, height, sourceX, sourceY,
                    sourceWidth, sourceHeight, textureWidth, textureHeight);
        } finally {
            graphics.setColor(previousColor[0], previousColor[1], previousColor[2], previousColor[3]);
            if (!wasBlendEnabled) {
                RenderSystem.disableBlend();
            }
        }
    }

    static void drawItem(GuiGraphics graphics, Font font, ItemStack stack, int x, int y) {
        graphics.renderItem(stack, x, y);
        graphics.renderItemDecorations(font, stack, x, y);
    }

    static void showTooltip(GuiGraphics graphics, Font font, Component text, int mouseX, int mouseY) {
        graphics.renderTooltip(font, text, mouseX, mouseY);
    }

    static void showItemTooltip(GuiGraphics graphics, Font font, ItemStack stack, int mouseX, int mouseY) {
        graphics.renderTooltip(font, stack, mouseX, mouseY);
    }

    static void requestResizeCursor(GuiGraphics graphics, String edge) {
        // 1.21.1 GuiGraphics does not expose per-frame cursor requests.
    }
}
