//? if >=26 {
package com.tkisor.nekojs.platform.compat;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
//? if >=26.3 {
/*import com.mojang.blaze3d.platform.InputConstants;
import org.lwjgl.sdl.SDLKeyboard;
*///?} else {
import org.lwjgl.glfw.GLFW;
//?}

/// Shared 26.x implementation of [McClientCompat.Impl] for both NeoForge and Fabric.
/// Registered through `META-INF/services/com.tkisor.nekojs.platform.compat.McClientCompat$Impl`.
public final class Mc26ClientCompat implements McClientCompat.Impl {

    @Override
    public Screen currentScreen() {
//? if >=26.2 {
/*        return Minecraft.getInstance().gui.screen();
*///?} else {
        return Minecraft.getInstance().screen;
//?}
    }

    @Override
    public void showScreen(Screen screen) {
//? if >=26.2 {
/*        Minecraft.getInstance().gui.setScreen(screen);
*///?} else {
        Minecraft.getInstance().setScreen(screen);
//?}
    }

    @Override
    public String renderBackendDescription() {
//? if >=26.2 {
/*        return RenderSystem.getBackendDescription();
*///?} else {
        return RenderSystem.getApiDescription();
//?}
    }

    @Override
    public void addOrUpdateSystemToast(SystemToast.SystemToastId id, Component title, Component description) {
//? if >=26.2 {
/*        SystemToast.addOrUpdate(Minecraft.getInstance().gui.toastManager(), id, title, description);
*///?} else {
        SystemToast.addOrUpdate(Minecraft.getInstance().getToastManager(), id, title, description);
//?}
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
//? if >=26.2 {
/*        return minecraft == null || minecraft.gameRenderer == null ? null : minecraft.gameRenderer.mainRenderTarget();
*///?} else {
        return minecraft == null ? null : minecraft.getMainRenderTarget();
//?}
    }

//? if >=26.3 {
/*    @Override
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
*///?} else {
    @Override
    public int modShift() {
        return GLFW.GLFW_MOD_SHIFT;
    }

    @Override
    public int modControl() {
        return GLFW.GLFW_MOD_CONTROL;
    }

    @Override
    public int modAlt() {
        return GLFW.GLFW_MOD_ALT;
    }

    @Override
    public int modSuper() {
        return GLFW.GLFW_MOD_SUPER;
    }

    @Override
    public String keyName(int key) {
        return GLFW.glfwGetKeyName(key, 0);
    }
//?}
}
//?}
