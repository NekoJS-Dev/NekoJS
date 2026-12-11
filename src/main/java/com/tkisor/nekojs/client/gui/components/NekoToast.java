// 26.x implementation; no version guard should appear in this file. The 1.21.1 implementation is the
// file of the same name under versions/1.21.1/src, so behavior changes here must be mirrored there.
package com.tkisor.nekojs.client.gui.components;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.util.Mth;

public class NekoToast {
    private String message = "";
    private long expiryTime = 0;

    public void show(String msg) {
        this.message = msg;
        this.expiryTime = System.currentTimeMillis() + 2000;
    }

    public void render(GuiGraphicsExtractor g, Font font, int screenWidth, int screenHeight) {
        if (System.currentTimeMillis() >= expiryTime) return;
        float yAnim = Math.clamp((2000f - (expiryTime - System.currentTimeMillis())) / 150f, 0f, 1f);
        int tw = font.width(message) + 20;
        int ty = screenHeight - 30 - (int) (15 * yAnim);
        g.fill(screenWidth / 2 - tw / 2, ty, screenWidth / 2 + tw / 2, ty + 16, 0xCC000000);
        g.outline(screenWidth / 2 - tw / 2, ty, tw, 16, 0xFF44FF44);
        g.centeredText(font, message, screenWidth / 2, ty + 4, -1);
    }
}
