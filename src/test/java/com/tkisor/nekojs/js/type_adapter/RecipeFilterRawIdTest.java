package com.tkisor.nekojs.js.type_adapter;

import com.google.gson.JsonParser;
import com.tkisor.nekojs.api.data.ValueConversionException;
import com.tkisor.nekojs.api.recipe.RecipeFilter;
import com.tkisor.nekojs.wrapper.event.server.RecipeEventJS;
import graal.graalvm.polyglot.Context;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class RecipeFilterRawIdTest {
    @Test
    void missingLogicalOperandsCannotBroadenRemovalEvenUnderNegation() {
        var event = new RecipeEventJS(Map.of(), null);
        event.setJson("test:one", "{}");
        event.setJson("test:two", "{}");
        try (var context = Context.newBuilder("js").build()) {
            var adapter = new RecipeFilterAdapter();
            for (String expression : List.of("({not:null})", "({and:null})", "({or:null})",
                    "({and:[null]})", "({not:[null]})", "({not:{or:[undefined]}})",
                    "({or:[{not:null}]})", "({not:null,id:'test:one'})")) {
                var input = context.eval("js", expression);
                var failure = assertThrows(ValueConversionException.class, () -> event.count(adapter.apply(input)), expression);
                assertTrue(failure.getMessage().contains("NEKO-5008"));
                assertThrows(ValueConversionException.class, () -> event.remove(adapter.apply(input)), expression);
                assertEquals(2, event.count(), expression);
            }
            assertEquals(2, event.count(adapter.apply(context.eval("js", "({})"))));
            assertEquals(2, event.count(adapter.apply(context.eval("js", "({and:[]})"))));
            assertEquals(0, event.count(adapter.apply(context.eval("js", "({or:[]})"))));
            event.remove(adapter.apply(context.eval("js", "({and:[null,{not:'test:two'}]})")));
            assertEquals(Set.of("test:two"), event.ids());
        }
    }

    @Test
    void idRemovalAcceptsNonObjectJsonWithoutInvokingNativePredicates() {
        var event = new RecipeEventJS(Map.of(), null);
        event.setJson("test:array", "[]");
        event.setJson("test:number", "7");
        event.setJson("test:null", "null");
        event.setJson("other:array", "[]");

        event.remove((holder, registries) -> fail("Non-object JSON cannot supply a native recipe"));
        event.remove(new RecipeFilter.Not(new RecipeFilter.ByType("minecraft:crafting_shaped")));
        assertEquals(4, event.count(), "An unknown recipe type must remain unknown under negation");

        event.remove(new RecipeFilter.ById("test:array"));
        event.remove(RecipeFilterExpressions.forId("/^test:(number|null)$/"));
        assertEquals(Set.of("other:array"), event.ids());
    }

    @Test
    void idExpressionsCanSelectAndRemoveRecipesWithoutAWorkingSerializer() {
        var id = Identifier.parse("test:broken");
        var json = JsonParser.parseString("{\"type\":\"test:missing\"}").getAsJsonObject();
        var event = new RecipeEventJS(Map.of(id, json, Identifier.parse("other:broken"), json), null);
        assertEquals(1, event.count(RecipeFilterExpressions.forId("/^TEST:broken$/i")));
        assertEquals(1, event.count(RecipeFilterExpressions.forMod("/^test$/")));
        assertNull(RecipeFilterExpressions.forGroup("/broken/").testRaw(id, json));

        try (var context = Context.newBuilder("js").build()) {
            var adapter = new RecipeFilterAdapter();
            assertEquals(1, event.count(adapter.apply(context.asValue(Pattern.compile("^test:")))));
            var expression = context.eval("js", "({id: /:broken$/g, mod: /^test$/})");
            expression.getMember("id").putMember("lastIndex", 4);
            RecipeFilter filter = adapter.apply(expression);
            assertEquals(1, event.count(filter));
            event.remove(filter);
            assertEquals(4, expression.getMember("id").getMember("lastIndex").asInt());
            assertEquals(Set.of("other:broken"), event.ids());
        }
    }
}
