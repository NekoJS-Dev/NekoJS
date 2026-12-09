package com.tkisor.nekojs.platform.compat;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import org.lwjgl.glfw.GLFW;

/// Fabric 26.1 implementation of [McClientCompat.Impl].
/// Registered through `META-INF/services/com.tkisor.nekojs.platform.compat.McClientCompat$Impl`.
public final class Fabric261ClientCompat implements McClientCompat.Impl {

    @Override
    public Screen currentScreen() {
        return Minecraft.getInstance().screen;
    }

    @Override
    public void showScreen(Screen screen) {
        Minecraft.getInstance().setScreen(screen);
    }

    @Override
    public String renderBackendDescription() {
        return RenderSystem.getApiDescription();
    }

    @Override
    public void addOrUpdateSystemToast(SystemToast.SystemToastId id, Component title, Component description) {
        SystemToast.addOrUpdate(Minecraft.getInstance().getToastManager(), id, title, description);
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
        return minecraft == null ? null : minecraft.getMainRenderTarget();
    }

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
}
