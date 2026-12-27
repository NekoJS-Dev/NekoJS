package com.tkisor.nekojs.client.ui;

import com.tkisor.nekojs.platform.compat.McClientCompat;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/// Shared retained JSX [Screen] lifecycle, narration, and host routing across Minecraft versions.
/// Version-specific render and input overrides live in [JsxScreen].
public abstract class AbstractJsxScreen extends Screen {
    private final boolean pausesGame;
    protected final JsxHostAdapter adapter;
    protected boolean disposed;
    protected int paintCount;

    protected AbstractJsxScreen(String title, boolean pausesGame, JsxHostAdapter adapter) {
        super(Component.literal(title == null ? "" : title));
        this.pausesGame = pausesGame;
        this.adapter = adapter;
    }

    @Override
    protected void init() {
        super.init();
        adapter.resize(width, height);
    }

    protected final void renderJsx(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        if (disposed) return;
        paintCount++;
        if (adapter.roots().isEmpty()) return;
        adapter.paintNodes(graphics, mouseX, mouseY);
    }

    protected final boolean dispatchClick(double mouseX, double mouseY, int button, int modifiers) {
        return !disposed && adapter.dispatchAt(mouseX, mouseY, "click", button, modifiers);
    }

    protected final boolean dispatchDrag(double mouseX, double mouseY, int button) {
        return !disposed && adapter.dispatchDrag(mouseX, mouseY, button);
    }

    protected final boolean dispatchRelease(double mouseX, double mouseY, int button) {
        return !disposed && adapter.dispatchRelease(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        return !disposed && adapter.dispatchScroll(mouseX, mouseY, scrollX, scrollY);
    }

    protected final boolean dispatchKey(int key, int modifiers) {
        return dispatchKey(key, McClientCompat.get().defaultShortcutKey(key), modifiers);
    }

    protected final boolean dispatchKey(int key, int shortcutKey, int modifiers) {
        if (disposed) return false;
        return adapter.key(key, shortcutKey, modifiers);
    }

    protected final boolean dispatchChar(int codepoint) {
        return !disposed && adapter.textInput(codepoint);
    }

    @Override
    public boolean isPauseScreen() {
        return adapter.pausesGame(pausesGame);
    }

    @Override
    public Component getTitle() {
        return Component.literal(adapter.screenTitle(super.getTitle().getString()));
    }

    @Override
    public Component getNarrationMessage() {
        String narration = adapter.narration();
        if (narration.isEmpty()) return super.getNarrationMessage();
        return adapter.narrationDisabled()
                ? Component.translatable("nekojs.gui.narration.disabled", narration)
                : Component.literal(narration);
    }

    @Override
    public void onClose() {
        if (adapter.close()) disposed = true;
    }

    @Override
    public void removed() {
        try {
            if (!disposed) {
                adapter.removedFromHost();
                disposed = true;
            }
        } finally {
            super.removed();
        }
    }

    boolean closeOnEscape() {
        return adapter.closeOnEscape();
    }

    public boolean isDisposed() {
        return disposed;
    }

    public int paintCount() {
        return paintCount;
    }
}
