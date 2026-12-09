package com.tkisor.nekojs.platform.compat;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;

/**
 * Client-side facade for compile-time symbol differences between versions.
 *
 * <p>The facade lives in neoforge-shared, which both 1.21.1 and 26.x compile, and covers the
 * differences between them:
 * <ul>
 *   <li>Mechanical renames from 26.1 to 26.2: {@code Minecraft#screen / setScreen} →
 *       {@code Gui#screen() / setScreen()}, {@code RenderSystem#getApiDescription()} →
 *       {@code getBackendDescription()};</li>
 *   <li>Shape differences from 26.x to 1.21.1: the toast manager is {@code ToastManager} in 26.x
 *       and {@code ToastComponent} in 1.21.1 (different type names, so it cannot appear in a shared
 *       signature, and {@link #addOrUpdateSystemToast} moves the whole operation down instead); the
 *       show-text HoverEvent is {@code HoverEvent.ShowText} in 26.x and
 *       {@code new HoverEvent(Action, ...)} in 1.21.1.</li>
 * </ul>
 * The implementations live in the per-version modules ({@code Nf1211ClientCompat} /
 * {@code Nf261ClientCompat} / {@code Nf262ClientCompat}, deliberately with different class names
 * because the drift comparison forbids the same name with a different body) and are resolved by
 * ServiceLoader through {@code META-INF/services} on first use.
 *
 * <p><strong>Reference this class only on client code paths</strong>: its signatures contain
 * client-only types, so loading this class on a dedicated server throws NoClassDefFoundError.
 */
public final class McClientCompat {

    private static final Impl IMPL = CompatServiceLoader.loadUnique(
            Impl.class,
            McClientCompat.class.getClassLoader(),
            "a per-version impl in the active version module (META-INF/services)");

    private McClientCompat() {}

    public static Impl get() {
        return IMPL;
    }

    public interface Impl {
        Screen currentScreen();

        void showScreen(Screen screen);

        /** 26.x: {@code RenderSystem.getApiDescription()}; renamed to getBackendDescription as of 26.2. */
        String renderBackendDescription();

        /**
         * Version-independent form of SystemToast.addOrUpdate. The toast manager type differs between the
         * two platforms, so the whole operation moves down into the implementation.
         */
        void addOrUpdateSystemToast(SystemToast.SystemToastId id, Component title, Component description);

        /**
         * Version-independent construction of a show-text HoverEvent (26.x HoverEvent.ShowText vs the
         * 1.21.1 Action constructor).
         */
        HoverEvent hoverEventShowText(Component text);

        /// Queues a task onto the client main-thread event loop (`Minecraft#schedule` on 26.x,
        /// `Minecraft#tell` on 1.21.1), always deferring execution rather than running inline.
        void scheduleClientTask(Runnable task);

        /// Returns the client's main framebuffer render target (`Minecraft#getMainRenderTarget` on
        /// 1.21.1 and 26.1.x, `Minecraft#gameRenderer.mainRenderTarget()` on 26.2.x), or `null` when
        /// the client or renderer has not initialized a render target.
        RenderTarget mainRenderTarget(Minecraft minecraft);

        /// Modifier bitmask for Shift (`GLFW.GLFW_MOD_SHIFT` on <26.3, `InputConstants.MOD_SHIFT` on >=26.3).
        int modShift();

        /// Modifier bitmask for Control (`GLFW.GLFW_MOD_CONTROL` on <26.3, `InputConstants.MOD_CONTROL` on >=26.3).
        int modControl();

        /// Modifier bitmask for Alt (`GLFW.GLFW_MOD_ALT` on <26.3, `InputConstants.MOD_ALT` on >=26.3).
        int modAlt();

        /// Modifier bitmask for Super/Command (`GLFW.GLFW_MOD_SUPER` on <26.3, `InputConstants.MOD_SUPER` on >=26.3).
        int modSuper();

        /// Returns whether the modifier bitmask has Shift active.
        default boolean hasShift(int modifiers) {
            return (modifiers & modShift()) != 0;
        }

        /// Returns whether the modifier bitmask has Control or Super active.
        default boolean hasControlOrSuper(int modifiers) {
            return (modifiers & (modControl() | modSuper())) != 0;
        }

        /// Logical shortcut key for Select All (`InputConstants.KEY_A` on <26.3, `InputConstants.KEYCODE_A` on >=26.3).
        default int shortcutKeyA() {
            return InputConstants.KEY_A;
        }

        /// Logical shortcut key for Copy (`InputConstants.KEY_C` on <26.3, `InputConstants.KEYCODE_C` on >=26.3).
        default int shortcutKeyC() {
            return InputConstants.KEY_C;
        }

        /// Logical shortcut key for Paste (`InputConstants.KEY_V` on <26.3, `InputConstants.KEYCODE_V` on >=26.3).
        default int shortcutKeyV() {
            return InputConstants.KEY_V;
        }

        /// Logical shortcut key for Cut (`InputConstants.KEY_X` on <26.3, `InputConstants.KEYCODE_X` on >=26.3).
        default int shortcutKeyX() {
            return InputConstants.KEY_X;
        }

        /// Maps a physical key constant to its default shortcut key when no logical shortcut key was supplied.
        default int defaultShortcutKey(int key) {
            return key;
        }

        /// Returns the platform display name for a key constant, or `null` when unnamed.
        String keyName(int key);

        /// Signals that a text input control gained focus (`TextInputManager#startTextInput` on >=26.3; no-op on <26.3).
        default void startTextInput(Object owner) {}

        /// Signals that a text input control lost focus (`TextInputManager#stopTextInput` on >=26.3; no-op on <26.3).
        default void stopTextInput(Object owner) {}

    }
}
