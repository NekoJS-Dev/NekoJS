package com.tkisor.nekojs.platform.compat;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;

/// Resolves version-specific client APIs through the active compatibility service.
/// Load this facade only on the client: its signatures reference client-only types.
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

        String renderBackendDescription();

        /// Adds or updates a system toast without exposing the version-specific toast manager.
        void addOrUpdateSystemToast(SystemToast.SystemToastId id, Component title, Component description);

        /// Creates a text hover event.
        HoverEvent hoverEventShowText(Component text);

        /// Queues work on the client main thread without running it inline.
        void scheduleClientTask(Runnable task);

        /// Returns the main framebuffer, or `null` if the client or render target is not ready.
        RenderTarget mainRenderTarget(Minecraft minecraft);

        /// Modifier bitmask for Shift.
        int modShift();

        /// Modifier bitmask for Control.
        int modControl();

        /// Modifier bitmask for Alt.
        int modAlt();

        /// Modifier bitmask for Super or Command.
        int modSuper();

        /// Returns whether the modifier bitmask has Shift active.
        default boolean hasShift(int modifiers) {
            return (modifiers & modShift()) != 0;
        }

        /// Returns whether the modifier bitmask has Control or Super active.
        default boolean hasControlOrSuper(int modifiers) {
            return (modifiers & (modControl() | modSuper())) != 0;
        }

        /// Logical shortcut key for Select All.
        default int shortcutKeyA() {
            return InputConstants.KEY_A;
        }

        /// Logical shortcut key for Copy.
        default int shortcutKeyC() {
            return InputConstants.KEY_C;
        }

        /// Logical shortcut key for Paste.
        default int shortcutKeyV() {
            return InputConstants.KEY_V;
        }

        /// Logical shortcut key for Cut.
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
