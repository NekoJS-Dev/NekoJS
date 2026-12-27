package com.tkisor.nekojs.wrapper.event.server;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.tkisor.nekojs.api.recipe.RecipeJsonPath;

import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/// Reusable for one replacement operation; each recipe supplies its own schema keys.
record RecipeJsonReplacement(Predicate<JsonElement> matchesField,
                             Predicate<JsonElement> matchesElement,
                             UnaryOperator<JsonElement> replacement,
                             Function<JsonObject, Iterable<String>> keys) {
    static RecipeJsonReplacement input(JsonElement value, Predicate<JsonElement> matchesField,
                                       Predicate<JsonElement> matchesElement, Function<JsonObject, Iterable<String>> keys) {
        return new RecipeJsonReplacement(matchesField, matchesElement, ignored -> value.deepCopy(), keys);
    }

    static RecipeJsonReplacement output(JsonElement value, Predicate<JsonElement> matches,
                                        Function<JsonObject, Iterable<String>> keys) {
        return new RecipeJsonReplacement(matches, matches, original -> replacementWithCount(original, value), keys);
    }

    boolean apply(JsonObject recipe, Set<String> slotKeys) {
        return visit(recipe, slotKeys, false);
    }

    boolean apply(JsonObject recipe, RecipeEventSchemas.Slots slots) {
        if (slots.recursive()) return apply(recipe, slots.keys());
        boolean modified = false;
        for (String path : slots.keys()) {
            modified |= RecipeJsonPath.replaceIfPresent(recipe, path, value -> {
                if (matchesField.test(value)) return replacement.apply(value);
                return visit(value, Set.of(), true) ? value : null;
            });
        }
        return modified;
    }

    private boolean visit(JsonElement node, Set<String> slotKeys, boolean inSlot) {
        boolean modified = false;
        if (node instanceof JsonArray array) {
            for (int i = 0; i < array.size(); i++) {
                JsonElement child = array.get(i);
                if (inSlot && matchesElement.test(child)) {
                    array.set(i, replacement.apply(child));
                    modified = true;
                } else {
                    modified |= visit(child, slotKeys, inSlot);
                }
            }
        } else if (node instanceof JsonObject object) {
            for (String key : keys.apply(object)) {
                JsonElement child = object.get(key);
                boolean childInSlot = inSlot || slotKeys.contains(key);
                if (childInSlot && matchesField.test(child)) {
                    object.add(key, replacement.apply(child));
                    modified = true;
                } else {
                    modified |= visit(child, slotKeys, childInSlot);
                }
            }
        }
        return modified;
    }

    private static JsonElement replacementWithCount(JsonElement original, JsonElement value) {
        JsonElement copy = value.deepCopy();
        if (original instanceof JsonObject source && copy instanceof JsonObject target
                && source.has("count") && !target.has("count")) {
            target.add("count", source.get("count").deepCopy());
        }
        return copy;
    }
}
