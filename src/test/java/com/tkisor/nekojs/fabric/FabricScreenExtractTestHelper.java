//? if fabric && >=26.4 {
/*package com.tkisor.nekojs.fabric;

import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;

import java.lang.reflect.Field;

/// Bridges [ScreenEvents.AfterExtract] signature differences between Fabric 26.1-26.3 and 26.4 for unit tests.
final class FabricScreenExtractTestHelper {

    private FabricScreenExtractTestHelper() {}

    static Event<ScreenEvents.AfterExtract> extractionEvent() {
        return EventFactory.createArrayBacked(ScreenEvents.AfterExtract.class,
                callbacks -> (screen, graphics) -> {
                    for (ScreenEvents.AfterExtract callback : callbacks) {
                        callback.afterExtract(screen, graphics);
                    }
                });
    }

    static void fireAfterExtract(
            Event<ScreenEvents.AfterExtract> event,
            Screen screen,
            GuiGraphicsExtractor graphics,
            int mouseX,
            int mouseY,
            float partialTick) {
        try {
            setField(graphics, "mouseX", mouseX);
            setField(graphics, "mouseY", mouseY);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Failed to initialize GuiGraphicsExtractor mouse coordinates", e);
        }
        event.invoker().afterExtract(screen, graphics);
    }

    private static void setField(Object target, String name, Object value) throws ReflectiveOperationException {
        Field field = GuiGraphicsExtractor.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
*///?} elif fabric {
/*package com.tkisor.nekojs.fabric;

import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;

/// Bridges [ScreenEvents.AfterExtract] signature differences between Fabric 26.1-26.3 and 26.4 for unit tests.
final class FabricScreenExtractTestHelper {

    private FabricScreenExtractTestHelper() {}

    static Event<ScreenEvents.AfterExtract> extractionEvent() {
        return EventFactory.createArrayBacked(ScreenEvents.AfterExtract.class,
                callbacks -> (screen, graphics, mouseX, mouseY, partialTick) -> {
                    for (ScreenEvents.AfterExtract callback : callbacks) {
                        callback.afterExtract(screen, graphics, mouseX, mouseY, partialTick);
                    }
                });
    }

    static void fireAfterExtract(
            Event<ScreenEvents.AfterExtract> event,
            Screen screen,
            GuiGraphicsExtractor graphics,
            int mouseX,
            int mouseY,
            float partialTick) {
        event.invoker().afterExtract(screen, graphics, mouseX, mouseY, partialTick);
    }
}
*///?}
