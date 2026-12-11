//? if >=26 {
package com.tkisor.nekojs.client.gui;

import com.mojang.blaze3d.platform.InputConstants;
import com.tkisor.nekojs.client.gui.dashboard.DashboardLayout;
import com.tkisor.nekojs.client.gui.dashboard.DashboardText;
import com.tkisor.nekojs.client.gui.dashboard.DashboardView;
import com.tkisor.nekojs.network.ErrorSummaryDTO;
import com.tkisor.nekojs.platform.compat.McClientCompat;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import java.util.List;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;

/** Minecraft API adapter for the approved blue-a-2 dashboard. */
public final class NekoErrorDashboardScreen extends AbstractErrorDashboardScreen {
    private NekoErrorDashboardScreen() { super(); }
    public static NekoErrorDashboardScreen create(List<ErrorSummaryDTO> errors) {
        var screen = new NekoErrorDashboardScreen();
        screen.updateErrors(errors);
        return screen;
    }
    @Override public void updateErrors(List<ErrorSummaryDTO> errors) { super.updateErrors(errors); }

//? if >=26.4 {
/*    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        int mouseX = graphics.mouseX();
        int mouseY = graphics.mouseY();
        view.paint(new DashboardView.Canvas() {
            @Override public void fill(DashboardLayout.Rect r, int color) {
                if (r.width() > 0 && r.height() > 0) graphics.fill(r.x(), r.y(), r.right(), r.bottom(), color);
            }
            @Override public void text(String text, int x, int y, int color) {
                graphics.text(font, Component.literal(text), x, y, color, false);
            }
            @Override public void clip(DashboardLayout.Rect r) { graphics.enableScissor(r.x(), r.y(), r.right(), r.bottom()); }
            @Override public void unclip() { graphics.disableScissor(); }
        }, mouseX, mouseY);
        if (searchBox.isVisible()) {
            var r = view.layout().search(); graphics.enableScissor(r.x(), r.y(), r.right(), r.bottom());
            try {
                searchBox.extractRenderState(graphics);
            } finally {
                graphics.disableScissor();
            }
        }
        String tooltip = view.tooltip(mouseX, mouseY);
        if (!tooltip.isEmpty()) graphics.setTooltipForNextFrame(font, Component.literal(DashboardText.display(tooltip)), mouseX, mouseY);
    }
*///?} else {
    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        view.paint(new DashboardView.Canvas() {
            @Override public void fill(DashboardLayout.Rect r, int color) {
                if (r.width() > 0 && r.height() > 0) graphics.fill(r.x(), r.y(), r.right(), r.bottom(), color);
            }
            @Override public void text(String text, int x, int y, int color) {
                graphics.text(font, Component.literal(text), x, y, color, false);
            }
            @Override public void clip(DashboardLayout.Rect r) { graphics.enableScissor(r.x(), r.y(), r.right(), r.bottom()); }
            @Override public void unclip() { graphics.disableScissor(); }
        }, mouseX, mouseY);
        if (searchBox.visible) {
            var r = view.layout().search(); graphics.enableScissor(r.x(), r.y(), r.right(), r.bottom());
            try {
                searchBox.extractRenderState(graphics, mouseX, mouseY, partialTick);
            } finally {
                graphics.disableScissor();
            }
        }
        String tooltip = view.tooltip(mouseX, mouseY);
        if (!tooltip.isEmpty()) graphics.setTooltipForNextFrame(font, Component.literal(DashboardText.display(tooltip)), mouseX, mouseY);
    }
//?}

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return true;
        DashboardView.Action action = view.click(event.x(), event.y());
        draggingSearch = action == DashboardView.Action.SEARCH;
        perform(action);
        if (draggingSearch) searchBox.mouseClicked(event, doubleClick);
        refreshLocation(false);
        return true;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (view.modal()) return true;
        if (draggingSearch && searchBox.isFocused()) searchBox.mouseDragged(event, dx, dy);
        else view.drag(event.x(), event.y());
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        view.release(); draggingSearch = false;
        searchBox.mouseReleased(event);
        return true;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        view.scroll(mouseX, mouseY, -scrollY * (font.lineHeight + 1) * 3);
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        int key = event.key();
        if (key == InputConstants.KEY_ESCAPE) { onClose(); return true; }
        if (view.modal()) {
            if (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_SPACE || key == InputConstants.KEY_NUMPADENTER) { view.dismissDialog(); syncSearch(); }
            else if (key == InputConstants.KEY_UP || key == InputConstants.KEY_PAGEUP) view.scrollFocused(-1, key == InputConstants.KEY_PAGEUP);
            else if (key == InputConstants.KEY_DOWN || key == InputConstants.KEY_PAGEDOWN) view.scrollFocused(1, key == InputConstants.KEY_PAGEDOWN);
            return true;
        }
        if (key == InputConstants.KEY_TAB) { view.tab(McClientCompat.get().hasShift(event.modifiers())); syncSearch(); return true; }
        if (searchBox.isFocused()) { searchBox.keyPressed(event); return true; }
        if (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_SPACE || key == InputConstants.KEY_NUMPADENTER) { perform(view.focus()); return true; }
        if (key == InputConstants.KEY_UP || key == InputConstants.KEY_DOWN) {
            int direction = key == InputConstants.KEY_UP ? -1 : 1;
            if (view.focus() == DashboardView.Action.LIST && !view.collapsed()) { view.moveSelection(direction); refreshLocation(false); }
            else view.scrollFocused(direction, false);
            return true;
        }
        if (key == InputConstants.KEY_PAGEUP || key == InputConstants.KEY_PAGEDOWN) view.scrollFocused(key == InputConstants.KEY_PAGEUP ? -1 : 1, true);
        return true;
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (view.modal()) return true;
        // Handle the character, not KEY_SLASH: opening search must not also insert '/'.
        if (event.codepoint() == '/' && !searchBox.isFocused()) { view.focusSearch(); syncSearch(); return true; }
        if (searchBox.isFocused()) searchBox.charTyped(event);
        return true;
    }

}
//?}
