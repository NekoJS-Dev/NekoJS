package com.tkisor.nekojs.client.ui;

import com.tkisor.nekojs.core.ui.BuiltinUiRuntime;
import com.tkisor.nekojs.network.ErrorSummaryDTO;
import com.tkisor.nekojs.platform.compat.McClientCompat;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;

import java.util.List;

/// 26.x screen shell for the bundled JSX error dashboard; all shared logic lives in
/// [AbstractBuiltinErrorDashboard].
public final class BuiltinErrorDashboard extends AbstractBuiltinErrorDashboard {

    public BuiltinErrorDashboard(BuiltinUiRuntime.Session session, List<ErrorSummaryDTO> errors,
                                 McClientCompat.Impl screens) {
        super(session, errors, screens);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        renderDashboard(graphics, mouseX, mouseY);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        return handleClick(event.x(), event.y(), event.button(), event.modifiers());
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        return handleDrag(event.x(), event.y(), event.button());
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        return handleRelease(event.x(), event.y(), event.button());
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        return handleKeyPressed(event.key(), event.modifiers());
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        return handleCharTyped(event.codepoint());
    }
}
