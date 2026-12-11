package com.tkisor.nekojs.client.ui;

import com.tkisor.nekojs.core.ui.BuiltinUiRuntime;
import com.tkisor.nekojs.network.ErrorSummaryDTO;
import com.tkisor.nekojs.platform.compat.McClientCompat;
import net.minecraft.client.gui.GuiGraphics;

import java.util.List;

/// 1.21.1 screen shell for the bundled JSX error dashboard; all shared logic lives in
/// [AbstractBuiltinErrorDashboard].
public final class BuiltinErrorDashboard extends AbstractBuiltinErrorDashboard {

    public BuiltinErrorDashboard(BuiltinUiRuntime.Session session, List<ErrorSummaryDTO> errors,
                                 McClientCompat.Impl screens) {
        super(session, errors, screens);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderDashboard(graphics, mouseX, mouseY);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        return handleClick(mouseX, mouseY, button, UiPlatform.currentMouseModifiers());
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dx, double dy) {
        return handleDrag(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        return handleRelease(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        return handleKeyPressed(key, modifiers);
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        return handleCharTyped(codePoint);
    }
}
