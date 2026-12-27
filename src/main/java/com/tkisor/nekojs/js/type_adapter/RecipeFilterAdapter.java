package com.tkisor.nekojs.js.type_adapter;

import com.tkisor.nekojs.api.AdapterInputShape;
import com.tkisor.nekojs.api.JSTypeAdapter;
import com.tkisor.nekojs.api.data.ValueConversionException;

import static com.tkisor.nekojs.api.AdapterInputShape.*;
import com.tkisor.nekojs.api.recipe.RecipeFilter;
import com.tkisor.nekojs.api.recipe.RecipeMatchContext;
import com.tkisor.nekojs.api.data.ConversionPrecedence;
import graal.graalvm.polyglot.Value;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import java.util.regex.Pattern;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/// Converts native filters, ID expressions, predicates, and nested conditions.
/// Object fields combine with AND; plain arrays combine with OR. An empty object
/// matches every recipe. Unknown keys and missing operands fail before matching.
public final class RecipeFilterAdapter implements JSTypeAdapter<RecipeFilter> {
    /// Supported filter object keys.
    public static final Set<String> KNOWN_KEYS = Set.of(
            "not", "and", "or", "output", "input", "mod", "group",
            "id", "idStartsWith", "idEndsWith", "idContains", "type", "recipeType");

    @Override
    public Class<RecipeFilter> getTargetClass() { return RecipeFilter.class; }

    @Override
    public ConversionPrecedence getPrecedence() {
        // The generic SAM conversion supplies (holder, registries), not our script match context.
        return ConversionPrecedence.HIGH;
    }

    @Override
    public List<AdapterInputShape> inputShapes() {
        AdapterInputShape expression = named("Expression", union(string(), raw("RegExp"), host(Pattern.class)));
        AdapterInputShape itemMatch = union(host(Ingredient.class), host(ItemStack.class));
        AdapterInputShape richInput = named("Input", union(itemMatch, object(
                Slot.req("match", itemMatch), Slot.opt("exact", bool()))));
        AdapterInputShape richOutput = named("Output", union(itemMatch,
                object(Slot.req("match", host(ItemStack.class)), Slot.opt("exact", bool())),
                object(Slot.req("match", host(Ingredient.class)), Slot.opt("exact", raw("false")))));
        return List.of(
                self(),
                expression,
                callable(List.of(Slot.req("match", host(RecipeMatchContext.class))), bool()),
                arrayOf(self()),
                named("Conditions", object(
                        Slot.opt("id", expression),
                        Slot.opt("mod", expression),
                        Slot.opt("group", expression),
                        Slot.opt("type", registry("RecipeSerializer")),
                        Slot.opt("recipeType", registry("RecipeType")),
                        Slot.opt("input", richInput),
                        Slot.opt("output", richOutput),
                        Slot.opt("not", self()),
                        Slot.opt("and", self()),
                        Slot.opt("or", self()),
                        Slot.opt("idStartsWith", string()),
                        Slot.opt("idEndsWith", string()),
                        Slot.opt("idContains", string()))));
    }

    @Override
    public boolean test(Value value) {
        return value != null && (value.isString() || value.canExecute()
                || RecipeFilterExpressions.isExpression(value) || value.hasMembers() || value.hasArrayElements());
    }

    @Override
    public RecipeFilter apply(Value value) {
        if (value == null || value.isNull()) return null;

        if (value.isHostObject() && value.asHostObject() instanceof RecipeFilter filter) return filter;
        if (RecipeFilterExpressions.isExpression(value)) return RecipeFilterExpressions.forId(value);
        if (value.canExecute()) return RecipeFilterExpressions.contextualCallback(value);
        if (value.isString()) return RecipeFilterExpressions.forId(value);

        if (value.hasArrayElements()) {
            return new RecipeFilter.Or(children(value));
        }

        // Unsupported scalars must not fall through to an empty, match-all conjunction.
        if (!value.hasMembers()) {
            throw new ValueConversionException(RecipeFilter.class, "recipe filter string / array / object",
                    value, "unsupported recipe filter value");
        }

        // Validate all keys before converting individual conditions.
        for (String key : value.getMemberKeys()) {
            if (!KNOWN_KEYS.contains(key)) {
                throw new ValueConversionException(RecipeFilter.class, "recipe filter object with documented keys",
                        value, "[NEKO-5003] RecipeFilterAdapter: unknown key '" + key + "'; expected documented filter keys; conditions must not be silently discarded");
            }
        }

        List<RecipeFilter> andFilters = new ArrayList<>();

        if (value.hasMember("not")) {
            andFilters.add(new RecipeFilter.Not(operand(value.getMember("not"), "not")));
        }

        if (value.hasMember("and")) {
            Value group = value.getMember("and");
            if (group != null && group.hasArrayElements()) {
                // Explicit conjunction arrays must not inherit the top-level array OR rule.
                andFilters.add(new RecipeFilter.And(children(group)));
            } else {
                andFilters.add(operand(group, "and"));
            }
        }

        if (value.hasMember("or")) {
            andFilters.add(operand(value.getMember("or"), "or"));
        }

        if (value.hasMember("output")) {
            andFilters.add(RecipeFilterItemMatch.output(value.getMember("output")));
        }

        if (value.hasMember("input")) {
            andFilters.add(RecipeFilterItemMatch.input(value.getMember("input")));
        }

        if (value.hasMember("mod")) {
            andFilters.add(RecipeFilterExpressions.forMod(value.getMember("mod")));
        }

        if (value.hasMember("group")) {
            andFilters.add(RecipeFilterExpressions.forGroup(value.getMember("group")));
        }

        if (value.hasMember("id")) {
            andFilters.add(RecipeFilterExpressions.forId(value.getMember("id")));
        }

        if (value.hasMember("idStartsWith")) {
            andFilters.add(new RecipeFilter.ByIdStartsWith(value.getMember("idStartsWith").asString()));
        }

        if (value.hasMember("idEndsWith")) {
            andFilters.add(new RecipeFilter.ByIdEndsWith(value.getMember("idEndsWith").asString()));
        }

        if (value.hasMember("idContains")) {
            andFilters.add(new RecipeFilter.ByIdContains(value.getMember("idContains").asString()));
        }

        if (value.hasMember("type")) {
            andFilters.add(new RecipeFilter.ByType(value.getMember("type").asString()));
        }
        if (value.hasMember("recipeType")) {
            andFilters.add(new RecipeFilter.ByRecipeType(value.getMember("recipeType").asString()));
        }

        if (andFilters.isEmpty()) {
            return new RecipeFilter.And(List.of());
        }
        return andFilters.size() == 1 ? andFilters.get(0) : new RecipeFilter.And(andFilters);
    }

    private RecipeFilter operand(Value value, String operator) {
        RecipeFilter filter = apply(value);
        if (filter == null) {
            throw new ValueConversionException(RecipeFilter.class, "recipe filter", value,
                    "[NEKO-5008] Missing recipe filter for '" + operator + "'.");
        }
        return filter;
    }

    private List<RecipeFilter> children(Value array) {
        List<RecipeFilter> children = new ArrayList<>();
        long size = array.getArraySize();
        for (long i = 0; i < size; i++) {
            RecipeFilter child = apply(array.getArrayElement(i));
            if (child != null) children.add(child);
        }
        // Keep optional entries in mixed arrays and the identities of explicit [].
        // Silently dropping every child could turn AND or a negated OR into match-all.
        if (size > 0 && children.isEmpty()) {
            throw new ValueConversionException(RecipeFilter.class, "recipe filter array", array,
                    "[NEKO-5008] A nonempty recipe filter array must contain a filter.");
        }
        return children;
    }
}
