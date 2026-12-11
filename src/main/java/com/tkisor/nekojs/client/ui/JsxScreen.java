package com.tkisor.nekojs.client.ui;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;

/// Minimal 26.x retained JSX screen shell delegating lifecycle and routing to [AbstractJsxScreen].
public final class JsxScreen extends AbstractJsxScreen {

    JsxScreen(String title, boolean pausesGame, JsxHostAdapter adapter) {
        super(title, pausesGame, adapter);
    }

//? if >=26.4 {
/*    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        renderJsx(graphics, graphics.mouseX(), graphics.mouseY());
    }
*///?} else {
    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        renderJsx(graphics, mouseX, mouseY);
    }
//?}

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        return dispatchClick(event.x(), event.y(), event.button(), event.modifiers());
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        return dispatchDrag(event.x(), event.y(), event.button());
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        return dispatchRelease(event.x(), event.y(), event.button());
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        //? if >=26.3 {
        /*return dispatchKey(event.key(), event.shortcutKey(), event.modifiers());
        *///?} else {
        return dispatchKey(event.key(), event.key(), event.modifiers());
        //?}
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        return dispatchChar(event.codepoint());
    }
}
