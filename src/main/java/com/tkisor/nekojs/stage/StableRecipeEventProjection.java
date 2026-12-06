package com.tkisor.nekojs.stage;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.tkisor.nekojs.api.data.ValueConversionException;
import com.tkisor.nekojs.api.recipe.RecipeEntryJS;
import com.tkisor.nekojs.api.recipe.RecipeFilter;
import com.tkisor.nekojs.api.recipe.RecipeJsonBuilder;
import com.tkisor.nekojs.api.recipe.RecipeJsonValue;
import com.tkisor.nekojs.api.recipe.StableRecipeBuilder;
import com.tkisor.nekojs.api.recipe.StableRecipeEntry;
import com.tkisor.nekojs.api.recipe.StableRecipeEvent;
import com.tkisor.nekojs.js.type_adapter.ItemStackAdapter;
import com.tkisor.nekojs.wrapper.event.server.RecipeEventJS;
import com.tkisor.nekojs.wrapper.item.IngredientResolver;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/// Projects a live [RecipeEventJS] onto the loader-neutral [StableRecipeEvent] contract.
public final class StableRecipeEventProjection implements StableRecipeEvent {
    private static final Pattern COUNTED_INGREDIENT = Pattern.compile("^([0-9]+)x\\s+(.+)$");
    private static final int MAX_INGREDIENTS = 9;
    private static final Set<String> KNOWN_FILTER_KEYS = Set.of(
            "not", "and", "or", "output", "input", "mod", "group",
            "id", "idStartsWith", "idEndsWith", "idContains", "type", "recipeType");

    private final RecipeEventJS event;

    public StableRecipeEventProjection(RecipeEventJS event) {
        this.event = Objects.requireNonNull(event, "event");
    }

    @Override
    public Set<String> ids() {
        return event.ids();
    }

    @Override
    public int count() {
        return event.count();
    }

    @Override
    public boolean exists(String id) {
        return event.exists(id);
    }

    @Override
    public String getJson(String id) {
        return event.getJson(id);
    }

    @Override
    public void setJson(String id, String json) {
        event.setJson(id, json);
    }

    @Override
    public void removeById(String id) {
        event.removeById(id);
    }

    @Override
    public String dump() {
        return event.dump();
    }

    @Override
    public void print() {
        event.print();
    }

    @Override
    public StableRecipeBuilder shapeless(String result, List<String> ingredients) {
        if (ingredients == null || ingredients.isEmpty()) {
            throw invalidIngredients(ingredients);
        }
        List<Ingredient> resolved = new ArrayList<>();
        for (Object entry : ingredients) {
            if (!(entry instanceof String text)) {
                throw invalidIngredients(entry);
            }
            String ingredientId = text.trim();
            int count = 1;
            var counted = COUNTED_INGREDIENT.matcher(ingredientId);
            if (counted.matches()) {
                try {
                    count = Integer.parseInt(counted.group(1));
                } catch (NumberFormatException failure) {
                    throw invalidIngredients(text);
                }
                ingredientId = counted.group(2);
            }
            if (count < 1 || count > MAX_INGREDIENTS - resolved.size()) {
                throw invalidIngredients(text);
            }
            Ingredient ingredient = IngredientResolver.fromString(ingredientId);
            resolved.addAll(Collections.nCopies(count, ingredient));
        }
        return new Builder(event.shapeless(ItemStackAdapter.stringToItemStack(result), resolved));
    }

    @Override
    public StableRecipeBuilder shaped(String result, List<String> pattern, Map<String, String> keys) {
        if (pattern == null || pattern.isEmpty()) {
            throw new IllegalArgumentException("Shaped recipe pattern must not be empty");
        }
        if (keys == null || keys.isEmpty()) {
            throw new IllegalArgumentException("Shaped recipe keys must not be empty");
        }
        List<String> rows = new ArrayList<>(pattern.size());
        for (Object row : pattern) {
            if (!(row instanceof String text)) {
                throw new IllegalArgumentException("Shaped recipe pattern rows must be strings");
            }
            rows.add(text);
        }
        Map<String, Ingredient> resolvedKeys = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : keys.entrySet()) {
            if (!(entry.getKey() instanceof String key) || key.length() != 1) {
                throw new IllegalArgumentException("Shaped recipe key must be a single character: " + entry.getKey());
            }
            if (!(entry.getValue() instanceof String ingredient) || ingredient.isBlank()) {
                throw new IllegalArgumentException("Shaped recipe ingredient for key '" + key + "' must be a non-blank string");
            }
            resolvedKeys.put(key, IngredientResolver.fromString(ingredient.trim()));
        }
        return new Builder(event.shaped(ItemStackAdapter.stringToItemStack(result), rows, resolvedKeys));
    }

    @Override
    public StableRecipeBuilder smelting(String result, String ingredient) {
        return new Builder(event.smelting(
                ItemStackAdapter.stringToItemStack(result),
                IngredientResolver.fromString(requireNonBlank(ingredient, "ingredient"))));
    }

    @Override
    public StableRecipeBuilder smelting(String result, String ingredient, float xp, int cookingTime) {
        return new Builder(event.smelting(
                ItemStackAdapter.stringToItemStack(result),
                IngredientResolver.fromString(requireNonBlank(ingredient, "ingredient")),
                xp,
                cookingTime));
    }

    @Override
    public StableRecipeBuilder blasting(String result, String ingredient) {
        return new Builder(event.blasting(
                ItemStackAdapter.stringToItemStack(result),
                IngredientResolver.fromString(requireNonBlank(ingredient, "ingredient"))));
    }

    @Override
    public StableRecipeBuilder blasting(String result, String ingredient, float xp, int cookingTime) {
        return new Builder(event.blasting(
                ItemStackAdapter.stringToItemStack(result),
                IngredientResolver.fromString(requireNonBlank(ingredient, "ingredient")),
                xp,
                cookingTime));
    }

    @Override
    public StableRecipeBuilder smoking(String result, String ingredient) {
        return new Builder(event.smoking(
                ItemStackAdapter.stringToItemStack(result),
                IngredientResolver.fromString(requireNonBlank(ingredient, "ingredient"))));
    }

    @Override
    public StableRecipeBuilder campfireCooking(String result, String ingredient) {
        return new Builder(event.campfireCooking(
                ItemStackAdapter.stringToItemStack(result),
                IngredientResolver.fromString(requireNonBlank(ingredient, "ingredient"))));
    }

    @Override
    public StableRecipeBuilder custom(String type, RecipeJsonValue value) {
        String normalizedType = requireNonBlank(type, "type");
        if (value == null) {
            throw new IllegalArgumentException("Custom recipe JSON must not be null");
        }
        return requireBuilder(event.custom(normalizedType, value));
    }

    @Override
    public StableRecipeBuilder custom(RecipeJsonValue value) {
        if (value == null) {
            throw new IllegalArgumentException("Custom recipe JSON must not be null");
        }
        return requireBuilder(event.custom(value));
    }

    @Override
    public int remove(Map<String, ?> filter) {
        RecipeFilter parsed = convertFilter(filter);
        int before = event.count();
        event.remove(parsed);
        return before - event.count();
    }

    @Override
    public int remove(String filter) {
        String normalized = requireNonBlank(filter, "filter");
        RecipeFilter parsed = stringIdFilter(normalized);
        int before = event.count();
        event.remove(parsed);
        return before - event.count();
    }

    @Override
    public int replaceInput(Map<String, ?> filter, String match, String replacement) {
        RecipeFilter parsed = convertFilter(filter);
        Ingredient matchIngredient = IngredientResolver.fromString(requireNonBlank(match, "match"));
        Ingredient replacementIngredient = requireNonEmptyIngredient(replacement, "replacement");
        Map<String, String> before = snapshotMatched(parsed);
        event.replaceInput(parsed, matchIngredient, replacementIngredient);
        return countChanged(before);
    }

    @Override
    public int replaceOutput(Map<String, ?> filter, String match, String replacement) {
        RecipeFilter parsed = convertFilter(filter);
        Ingredient matchIngredient = IngredientResolver.fromString(requireNonBlank(match, "match"));
        var replacementStack = ItemStackAdapter.stringToItemStack(requireNonBlank(replacement, "replacement"));
        Map<String, String> before = snapshotMatched(parsed);
        event.replaceOutput(parsed, matchIngredient, replacementStack);
        return countChanged(before);
    }

    @Override
    public int forEach(Map<String, ?> filter, Consumer<StableRecipeEntry> action) {
        Objects.requireNonNull(action, "action");
        List<RecipeEntryJS> matched = event.find(convertFilter(filter));
        for (RecipeEntryJS entry : matched) {
            action.accept(new Entry(entry));
        }
        return matched.size();
    }

    @Override
    public int modify(Map<String, ?> filter, Consumer<StableRecipeEntry> action) {
        return forEach(filter, action);
    }

    @Override
    public int stage(Map<String, String> filter, String stage) {
        return event.stage(convertStringFilter(filter), stage);
    }

    @Override
    public int stage(Map<String, String> filter, String stage, String scope) {
        return event.stage(convertStringFilter(filter), stage, scope);
    }

    private Map<String, String> snapshotMatched(RecipeFilter filter) {
        Map<String, String> snapshot = new LinkedHashMap<>();
        for (RecipeEntryJS entry : event.find(filter)) {
            snapshot.put(entry.id(), entry.json().toString());
        }
        return snapshot;
    }

    private int countChanged(Map<String, String> before) {
        int changed = 0;
        for (Map.Entry<String, String> entry : before.entrySet()) {
            String after = event.getJson(entry.getKey());
            if (!Objects.equals(entry.getValue(), after)) {
                changed++;
            }
        }
        return changed;
    }

    private static StableRecipeBuilder requireBuilder(RecipeJsonBuilder builder) {
        if (builder == null) {
            throw new IllegalArgumentException("Custom recipe JSON must declare a string 'type' field");
        }
        return new Builder(builder);
    }

    private static String requireNonBlank(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Recipe " + name + " must not be blank");
        }
        return value.trim();
    }

    private static Ingredient requireNonEmptyIngredient(String raw, String name) {
        String normalized = requireNonBlank(raw, name);
        final Ingredient ingredient;
        try {
            ingredient = IngredientResolver.fromString(normalized);
        } catch (UnsupportedOperationException empty) {
            throw new IllegalArgumentException("Recipe " + name + " resolved to an empty ingredient: " + normalized, empty);
        }
        if (ingredient == null || ingredient.isEmpty()) {
            throw new IllegalArgumentException("Recipe " + name + " resolved to an empty ingredient: " + normalized);
        }
        return ingredient;
    }

    private static RecipeFilter convertStringFilter(Map<String, String> filter) {
        if (filter == null) {
            throw new ValueConversionException(Map.class, "recipe filter with string conditions", null,
                    "recipe filter is required");
        }
        Map<String, Object> conditions = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : filter.entrySet()) {
            if (!(entry.getKey() instanceof String key) || !(entry.getValue() instanceof String value)) {
                throw new ValueConversionException(Map.class, "recipe filter with string conditions", filter,
                        "recipe filter keys and values must be strings");
            }
            conditions.put(key, value);
        }
        return buildMapFilter(conditions);
    }

    private static RecipeFilter convertFilter(Map<String, ?> filter) {
        if (filter == null) {
            throw new ValueConversionException(Map.class, "recipe filter object", null,
                    "recipe filter is required");
        }
        return buildMapFilter(filter);
    }

    private static RecipeFilter buildFilterValue(Object value) {
        if (value instanceof String text) {
            return stringIdFilter(requireNonBlank(text, "filter"));
        }
        if (value instanceof Map<?, ?> map) {
            return buildMapFilter(map);
        }
        if (value instanceof List<?> list) {
            List<RecipeFilter> children = new ArrayList<>(list.size());
            for (Object element : list) {
                children.add(buildFilterValue(element));
            }
            return new RecipeFilter.Or(children);
        }
        throw new ValueConversionException(RecipeFilter.class, "recipe filter string, list, or map", value,
                "unsupported recipe filter value");
    }

    private static RecipeFilter buildMapFilter(Map<?, ?> filter) {
        for (Object rawKey : filter.keySet()) {
            if (!(rawKey instanceof String key)) {
                throw new ValueConversionException(Map.class, "recipe filter object with string keys", filter,
                        "recipe filter keys must be strings");
            }
            if (!KNOWN_FILTER_KEYS.contains(key)) {
                throw new ValueConversionException(RecipeFilter.class, "recipe filter object with documented keys",
                        filter, "[NEKO-5003] StableRecipeEvent: unknown filter key '" + key + "'");
            }
        }
        List<RecipeFilter> andFilters = new ArrayList<>();
        if (filter.containsKey("not")) {
            andFilters.add(new RecipeFilter.Not(buildFilterValue(filter.get("not"))));
        }
        if (filter.containsKey("and")) {
            Object rawAnd = filter.get("and");
            if (rawAnd instanceof List<?> list) {
                List<RecipeFilter> children = new ArrayList<>(list.size());
                for (Object element : list) {
                    children.add(buildFilterValue(element));
                }
                andFilters.add(new RecipeFilter.And(children));
            } else {
                andFilters.add(buildFilterValue(rawAnd));
            }
        }
        if (filter.containsKey("or")) {
            andFilters.add(buildFilterValue(filter.get("or")));
        }
        if (filter.containsKey("output")) {
            andFilters.add(itemMatchFilter(requireFilterString(filter.get("output"), "output"), false));
        }
        if (filter.containsKey("input")) {
            andFilters.add(itemMatchFilter(requireFilterString(filter.get("input"), "input"), true));
        }
        if (filter.containsKey("mod")) {
            andFilters.add(modFilter(requireFilterString(filter.get("mod"), "mod")));
        }
        if (filter.containsKey("group")) {
            andFilters.add(groupFilter(requireString(filter.get("group"), "group")));
        }
        if (filter.containsKey("id")) {
            andFilters.add(stringIdFilter(requireFilterString(filter.get("id"), "id")));
        }
        if (filter.containsKey("idStartsWith")) {
            andFilters.add(new RecipeFilter.ByIdStartsWith(requireFilterString(filter.get("idStartsWith"), "idStartsWith")));
        }
        if (filter.containsKey("idEndsWith")) {
            andFilters.add(new RecipeFilter.ByIdEndsWith(requireFilterString(filter.get("idEndsWith"), "idEndsWith")));
        }
        if (filter.containsKey("idContains")) {
            andFilters.add(new RecipeFilter.ByIdContains(requireFilterString(filter.get("idContains"), "idContains")));
        }
        if (filter.containsKey("type")) {
            andFilters.add(new RecipeFilter.ByType(requireFilterString(filter.get("type"), "type")));
        }
        if (filter.containsKey("recipeType")) {
            andFilters.add(new RecipeFilter.ByRecipeType(requireFilterString(filter.get("recipeType"), "recipeType")));
        }
        if (andFilters.isEmpty()) {
            return new RecipeFilter.And(List.of());
        }
        return andFilters.size() == 1 ? andFilters.getFirst() : new RecipeFilter.And(andFilters);
    }

    private static RecipeFilter stringIdFilter(String raw) {
        if ("*".equals(raw)) {
            return new RecipeFilter.And(List.of());
        }
        if ("-".equals(raw)) {
            return new RecipeFilter.Or(List.of());
        }
        if (raw.startsWith("/")) {
            Pattern regex = compileSlashRegex(raw);
            return (holder, registries) -> regex.matcher(RecipeEventJS.recipeHolderId(holder).toString()).find();
        }
        return new RecipeFilter.ById(raw);
    }

    private static RecipeFilter modFilter(String raw) {
        if (raw.startsWith("/")) {
            Pattern regex = compileSlashRegex(raw);
            return (holder, registries) -> regex.matcher(RecipeEventJS.recipeHolderId(holder).getNamespace()).find();
        }
        return new RecipeFilter.ByMod(raw);
    }

    private static RecipeFilter groupFilter(String raw) {
        if (raw.startsWith("/")) {
            Pattern regex = compileSlashRegex(raw);
            return (holder, registries) -> regex.matcher(RecipeEventJS.recipeGroup(holder.value())).find();
        }
        return new RecipeFilter.ByGroup(raw);
    }

    private static RecipeFilter itemMatchFilter(String raw, boolean input) {
        if (raw.startsWith("@") || raw.startsWith("/") || "*".equals(raw)) {
            final Ingredient expected;
            try {
                expected = IngredientResolver.fromString(raw);
            } catch (UnsupportedOperationException empty) {
                return new RecipeFilter.Or(List.of());
            }
            if (expected == null || expected.isEmpty()) {
                return new RecipeFilter.Or(List.of());
            }
            if (!input) {
                return (holder, registries) -> expected.test(RecipeEventJS.getRecipeOutputStack(holder.value(), registries));
            }
            return (holder, registries) -> {
                for (Ingredient actual : RecipeEventJS.getIngredients(holder.value())) {
                    if (overlaps(expected, actual)) {
                        return true;
                    }
                }
                return false;
            };
        }
        return input ? new RecipeFilter.ByInput(raw) : new RecipeFilter.ByOutput(raw);
    }

    private static boolean overlaps(Ingredient expected, Ingredient actual) {
        for (ItemStack candidate : RecipeEventJS.getIngredientStacks(expected)) {
            if (expected.test(candidate) && actual.test(candidate)) {
                return true;
            }
        }
        for (ItemStack candidate : RecipeEventJS.getIngredientStacks(actual)) {
            if (expected.test(candidate) && actual.test(candidate)) {
                return true;
            }
        }
        return false;
    }

    private static Pattern compileSlashRegex(String raw) {
        int end = raw.lastIndexOf('/');
        if (end <= 0) {
            throw new ValueConversionException(RecipeFilter.class, "recipe filter expression", raw,
                    "[NEKO-4054] Invalid slash regular expression: Unclosed slash regular expression");
        }
        int flags = 0;
        for (char flag : raw.substring(end + 1).toCharArray()) {
            flags |= switch (flag) {
                case 'd' -> Pattern.UNIX_LINES;
                case 'i' -> Pattern.CASE_INSENSITIVE;
                case 'x' -> Pattern.COMMENTS;
                case 'm' -> Pattern.MULTILINE;
                case 's' -> Pattern.DOTALL;
                case 'u' -> Pattern.UNICODE_CASE;
                case 'U' -> Pattern.UNICODE_CHARACTER_CLASS;
                default -> throw new ValueConversionException(RecipeFilter.class, "recipe filter expression", raw,
                        "[NEKO-4054] Invalid slash regular expression: Unsupported slash regular-expression flag: " + flag);
            };
        }
        try {
            return Pattern.compile(raw.substring(1, end), flags);
        } catch (IllegalArgumentException failure) {
            throw new ValueConversionException(RecipeFilter.class, "recipe filter expression", raw,
                    "[NEKO-4054] Invalid slash regular expression: " + failure.getMessage(), failure);
        }
    }

    private static String requireString(Object value, String key) {
        if (!(value instanceof String text)) {
            throw new ValueConversionException(String.class, "string for recipe filter key '" + key + "'",
                    value, "recipe filter '" + key + "' must be a string");
        }
        return text;
    }

    private static String requireFilterString(Object value, String key) {
        if (!(value instanceof String text) || text.isBlank()) {
            throw new ValueConversionException(String.class, "non-blank string for recipe filter key '" + key + "'",
                    value, "recipe filter '" + key + "' must be a non-blank string");
        }
        return text.trim();
    }

    private static ValueConversionException invalidIngredients(Object value) {
        return new ValueConversionException(List.class, "one to nine ingredient slots", value,
                "expected ingredient strings with positive counts within the shapeless recipe limit");
    }

    private final class Entry implements StableRecipeEntry {
        private RecipeEntryJS entry;

        private Entry(RecipeEntryJS entry) {
            this.entry = entry;
        }

        @Override
        public String id() {
            return entry.id();
        }

        @Override
        public String type() {
            return entry.type();
        }

        @Override
        public String group() {
            return entry.group();
        }

        @Override
        public StableRecipeEntry group(String group) {
            entry.group(group);
            return this;
        }

        @Override
        public String getJson() {
            return entry.json().toString();
        }

        @Override
        public void setJson(String json) {
            String normalized = requireNonBlank(json, "json");
            JsonElement parsed = JsonParser.parseString(normalized);
            if (!parsed.isJsonObject()) {
                throw new IllegalArgumentException("Recipe JSON must be a JSON object for recipe: " + entry.id());
            }
            String id = entry.id();
            event.setJson(id, normalized);
            RecipeEntryJS updated = event.get(id);
            if (updated == null) {
                throw new IllegalStateException("Recipe disappeared after setJson: " + id);
            }
            this.entry = updated;
        }

        @Override
        public void remove() {
            event.removeById(entry.id());
        }
    }

    private static final class Builder implements StableRecipeBuilder {
        private final RecipeJsonBuilder recipe;

        private Builder(RecipeJsonBuilder recipe) {
            this.recipe = recipe;
        }

        @Override
        public StableRecipeBuilder id(String id) {
            if (id != null) {
                int separator = id.indexOf(':');
                id = separator < 0 ? id.trim()
                        : id.substring(0, separator).trim() + ':' + id.substring(separator + 1).trim();
            }
            recipe.id(id);
            return this;
        }

        @Override
        public StableRecipeBuilder group(String group) {
            recipe.group(group);
            return this;
        }

        @Override
        public StableRecipeBuilder stage(String stage) {
            recipe.stage(stage);
            return this;
        }

        @Override
        public StableRecipeBuilder stage(String stage, String scope) {
            recipe.stage(stage, scope);
            return this;
        }
    }
}
