package com.tkisor.nekojs.platform.compat;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import org.lwjgl.sdl.SDLKeyboard;

/// Fabric 26.3 implementation of [McClientCompat.Impl].
/// Registered through `META-INF/services/com.tkisor.nekojs.platform.compat.McClientCompat$Impl`.
public final class Fabric263ClientCompat implements McClientCompat.Impl {

    @Override
    public Screen currentScreen() {
        return Minecraft.getInstance().gui.screen();
    }

    @Override
    public void showScreen(Screen screen) {
        Minecraft.getInstance().gui.setScreen(screen);
    }

    @Override
    public String renderBackendDescription() {
        return RenderSystem.getBackendDescription();
    }

    @Override
    public void addOrUpdateSystemToast(SystemToast.SystemToastId id, Component title, Component description) {
        SystemToast.addOrUpdate(Minecraft.getInstance().gui.toastManager(), id, title, description);
    }

    @Override
    public HoverEvent hoverEventShowText(Component text) {
        return new HoverEvent.ShowText(text);
    }

    @Override
    public void scheduleClientTask(Runnable task) {
        Minecraft.getInstance().schedule(task);
    }

    @Override
    public RenderTarget mainRenderTarget(Minecraft minecraft) {
        return minecraft == null || minecraft.gameRenderer == null ? null : minecraft.gameRenderer.mainRenderTarget();
    }

    @Override
    public int modShift() {
        return InputConstants.MOD_SHIFT;
    }

    @Override
    public int modControl() {
        return InputConstants.MOD_CONTROL;
    }

    @Override
    public int modAlt() {
        return InputConstants.MOD_ALT;
    }

    @Override
    public int modSuper() {
        return InputConstants.MOD_SUPER;
    }

    @Override
    public int shortcutKeyA() {
        return InputConstants.KEYCODE_A;
    }

    @Override
    public int shortcutKeyC() {
        return InputConstants.KEYCODE_C;
    }

    @Override
    public int shortcutKeyV() {
        return InputConstants.KEYCODE_V;
    }

    @Override
    public int shortcutKeyX() {
        return InputConstants.KEYCODE_X;
    }

    @Override
    public int defaultShortcutKey(int key) {
        return switch (key) {
            case InputConstants.KEY_A -> InputConstants.KEYCODE_A;
            case InputConstants.KEY_C -> InputConstants.KEYCODE_C;
            case InputConstants.KEY_V -> InputConstants.KEYCODE_V;
            case InputConstants.KEY_X -> InputConstants.KEYCODE_X;
            default -> key;
        };
    }

    @Override
    public String keyName(int key) {
        int keycode = SDLKeyboard.SDL_GetKeyFromScancode(key, (short) 0, false);
        String name = SDLKeyboard.SDL_GetKeyName(keycode);
        return name == null || name.isEmpty() ? null : name;
    }

    @Override
    public void startTextInput(Object owner) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft != null && minecraft.textInputManager() != null) {
            minecraft.textInputManager().startTextInput(owner);
        }
    }

    @Override
    public void stopTextInput(Object owner) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft != null && minecraft.textInputManager() != null) {
            minecraft.textInputManager().stopTextInput(owner);
        }
    }
}
