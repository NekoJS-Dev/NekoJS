package com.tkisor.nekojs.client.ui;

import net.minecraft.client.gui.GuiGraphics;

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
        return dispatchClick(mouseX, mouseY, button, UiPlatform.currentMouseModifiers());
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
}
