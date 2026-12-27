package com.tkisor.nekojs.js.type_adapter;

import com.tkisor.nekojs.api.data.TextArgument;
import com.tkisor.nekojs.api.data.TextValue;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;

class ComponentAdapterTranslationTest {
    @Test
    void fallbackIsSeparateFromTheFormatArguments() {
        var text = TextValue.translatable("nekojs.test.missing.key", "Count %s",
                List.of(new TextArgument.NumberValue(7)));
        var component = ComponentAdapter.convert(text);
        var contents = assertInstanceOf(TranslatableContents.class, component.getContents());
        assertEquals("Count %s", contents.getFallback());
        assertArrayEquals(new Object[]{7}, contents.getArgs());
        assertEquals("Count 7", component.getString());
    }

    @Test
    void anAvailableTranslationKeepsItsOwnArgumentOrder() {
        var args = List.<TextArgument>of(new TextArgument.StringValue("Alex"), new TextArgument.StringValue("Hi"));
        var withFallback = ComponentAdapter.convert(TextValue.translatable("chat.type.text", "Other %s", args));
        var ordinary = ComponentAdapter.convert(TextValue.translatable("chat.type.text", args));
        assertNull(assertInstanceOf(TranslatableContents.class, ordinary.getContents()).getFallback());
        assertEquals(Component.translatable("chat.type.text", "Alex", "Hi").getString(), ordinary.getString());
        assertEquals(ordinary.getString(), withFallback.getString());
    }
}
