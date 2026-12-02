package com.tkisor.nekojs.client.ui;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import org.lwjgl.glfw.GLFW;

/// Minimal 1.21.1 retained JSX screen shell delegating lifecycle and routing to [AbstractJsxScreen].
public final class JsxScreen extends AbstractJsxScreen {

    JsxScreen(String title, boolean pausesGame, JsxHostAdapter adapter) {
        super(title, pausesGame, adapter);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        if (minecraft != null && minecraft.gameRenderer != null) {
            renderBackground(graphics, mouseX, mouseY, partialTick);
        }
        renderJsx(graphics, mouseX, mouseY);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        return dispatchClick(mouseX, mouseY, button, currentMouseModifiers());
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dx, double dy) {
        return dispatchDrag(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        return dispatchRelease(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        return dispatchKey(key, modifiers);
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        return dispatchChar(codePoint);
    }

    private static int currentMouseModifiers() {
        int modifiers = 0;
        if (Screen.hasShiftDown()) modifiers |= GLFW.GLFW_MOD_SHIFT;
        if (Screen.hasControlDown()) modifiers |= GLFW.GLFW_MOD_CONTROL;
        if (Screen.hasAltDown()) modifiers |= GLFW.GLFW_MOD_ALT;
        return modifiers;
    }
}
