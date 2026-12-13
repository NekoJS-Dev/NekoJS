package com.tkisor.nekojs.wrapper.item;

import com.mojang.datafixers.util.Either;
import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.api.data.NekoId;
import com.tkisor.nekojs.api.data.ValueConversionException;
//? if neoforge {
import com.tkisor.nekojs.api.inject.ItemStackExtension;
//?}
import com.tkisor.nekojs.holder.NamespaceHolderSet;
import com.tkisor.nekojs.holder.PredicateHolderSet;
import com.tkisor.nekojs.holder.RegexHolderSet;
import graal.graalvm.polyglot.Value;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.HolderSet;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
//? if neoforge {
import net.neoforged.neoforge.common.crafting.CompoundIngredient;
import net.neoforged.neoforge.common.crafting.DifferenceIngredient;
import net.neoforged.neoforge.common.crafting.IntersectionIngredient;
import net.neoforged.neoforge.registries.holdersets.AnyHolderSet;
//?}
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public final class IngredientResolver {
    private IngredientResolver() {}

    /** The 26.x DefaultedRegistry has no asLookup(); the lookup comes from the vanilla RegistryAccess. */
    private static final HolderLookup.RegistryLookup<Item> ITEM_LOOKUP =
        RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY).lookupOrThrow(Registries.ITEM);

    private static final TagKey<Item> EMPTY_INGREDIENT_TAG =
        TagKey.create(Registries.ITEM, Identifier.fromNamespaceAndPath("nekojs", "empty"));

    private static final HolderSet<Item> EMPTY_HOLDER_SET = new HolderSet.ListBacked<>() {
        @Override
        protected List<Holder<Item>> contents() {
            return List.of();
        }

        @Override
        public boolean isBound() {
            return true;
        }

        @Override
        public Either<TagKey<Item>, List<Holder<Item>>> unwrap() {
            return Either.left(EMPTY_INGREDIENT_TAG);
        }

        @Override
        public Optional<TagKey<Item>> unwrapKey() {
            return Optional.of(EMPTY_INGREDIENT_TAG);
        }

        @Override
        public boolean contains(Holder<Item> value) {
            return false;
        }
    };

    private static Ingredient emptyIngredient() {
        return Ingredient.of(EMPTY_HOLDER_SET);
    }

    private static Ingredient ingredientOfItems(Item[] items) {
        Item[] valid = java.util.Arrays.stream(items).filter(item -> item != null && item != Items.AIR).toArray(Item[]::new);
        return valid.length == 0 ? emptyIngredient() : Ingredient.of(valid);
    }

    /// Reuses compiled script patterns by source across recipe loads. Invalid patterns
    /// throw `PatternSyntaxException` and are not cached.
    private static final Map<String, Pattern> REGEX_CACHE = new ConcurrentHashMap<>();

    /// Remembers the original {@link TagKey} for {@link #tagOriginOf}. Weak keys avoid
    /// retaining short-lived ingredients after recipe reloads.
    private static final Map<Ingredient, TagKey<Item>> TAG_ORIGIN =
        Collections.synchronizedMap(new WeakHashMap<>());

    private static Pattern compiledRegex(String regex) {
        Pattern cached = REGEX_CACHE.get(regex);
        if (cached == null) {
            cached = Pattern.compile(regex);
            REGEX_CACHE.put(regex, cached);
        }
        return cached;
    }

    // ===================== String prefix dispatch =====================

    public static Ingredient fromString(String raw) {
        String s = normalizeRaw(raw);
        char c = s.charAt(0);
        return switch (c) {
            case '*' -> allItemsSnapshot();
            case '@' -> ingredientOfHolders(new NamespaceHolderSet<>(ITEM_LOOKUP, s.substring(1)));
            case '/' -> {
                String body = (s.length() > 2 && s.charAt(s.length() - 1) == '/')
                    ? s.substring(1, s.length() - 1) : s.substring(1);
                yield ingredientOfHolders(new RegexHolderSet<>(ITEM_LOOKUP, compiledRegex(body)));
            }
            default -> fromItemOrTagId(s);
        };
    }

    private static Ingredient fromItemOrTagId(String s) {
        Identifier location = Identifier.tryParse(s.startsWith("#") ? s.substring(1) : s);
        if (location == null) {
            throw new ValueConversionException(Ingredient.class, "item id / #tag / @mod / * / /regex/", s,
                "invalid identifier: " + s);
        }
        if (s.startsWith("#")) {
            TagKey<Item> tagKey = TagKey.create(Registries.ITEM, location);
            var tag = BuiltInRegistries.ITEM.get(tagKey);
            if (tag.isEmpty()) {
                throw new ValueConversionException(Ingredient.class, "existing item tag", s, "item tag not found: " + s);
            }
            Ingredient ingredient = Ingredient.of(tag.get());
            TAG_ORIGIN.put(ingredient, tagKey);
            return ingredient;
        }
        Item item = BuiltInRegistries.ITEM.getOptional(location)
            .orElseThrow(() -> new ValueConversionException(Ingredient.class, "registered item id", s,
                "item not found: " + s));
        return Ingredient.of(item);
    }

    public static Ingredient fromNekoId(NekoId id) {
        return fromString(id.toString());
    }

    public static Ingredient fromItem(Item item) {
        return Ingredient.of(item);
    }

    public static Ingredient fromStack(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return emptyIngredient();
//? if neoforge {
        return ((ItemStackExtension) (Object) stack).neko$asIngredient();
//?} else {
/*        // fabric has no ItemStackExtension injection: degrade to a plain item (dropping data components); the fabric
        // side of 26.x component ingredients lands with the ItemStackExtension port batch (see docs/fabric-port-status.md)
        return Ingredient.of(stack.getItem());
*///?}
    }

    public static Ingredient fromIngredient(Ingredient ingredient) {
        return ingredient;
    }

    public static Ingredient fromWrapper(IngredientJS wrapper) {
        return wrapper.unwrap();
    }

    /** Wildcard matching every registered item (snapshot semantics: ingredientOfHolders already flattens to Item[]). */
    public static Ingredient wildcard() {
        return allItemsSnapshot();
    }

    /// Returns the original {@link TagKey}, or `null` if none was recorded. The built-in
    /// registry and the data pack's `RegistryOps` may have different owners. Serialize the
    /// tag by ID so the current registry resolves it rather than reusing a bound holder set.
    public static TagKey<Item> tagOriginOf(Ingredient ingredient) {
        return ingredient == null ? null : TAG_ORIGIN.get(ingredient);
    }

    /** Inverted ingredient: matches every item except the excluded ones. */
    public static Ingredient not(Ingredient excluded) {
//? if neoforge {
        return DifferenceIngredient.of(wildcard(), excluded);
//?} else {
/*        // fabric has no DifferenceIngredient: wildcard snapshot minus the excluded match set (equivalent at the expansion level)
        @SuppressWarnings("deprecation")
        var excludedItems = excluded.items().map(Holder::value).collect(java.util.stream.Collectors.toSet());
        return ingredientOfItems(ITEM_LOOKUP.listElements().map(Holder::value)
                .filter(item -> item != Items.AIR && !excludedItems.contains(item)).toArray(Item[]::new));
*///?}
    }

    // ===================== fromValue entry point (string/object/array/host) =====================

    public static Ingredient fromValue(Value value) {
        if (value == null || value.isNull()) return emptyIngredient();
        if (value.isString()) return fromString(value.asString());
        if (value.isHostObject()) {
            Object obj = value.asHostObject();
            if (obj instanceof IngredientJS wrapper) return fromWrapper(wrapper);
            if (obj instanceof Ingredient ingredient) return fromIngredient(ingredient);
            if (obj instanceof ItemStack stack) return fromStack(stack);
            if (obj instanceof Item item) return fromItem(item);
            if (obj instanceof NekoId id) return fromNekoId(id);
        }
        if (value.hasArrayElements()) return compound(value);
        if (value.hasMembers()) return fromObject(value);
        throw new ValueConversionException(Ingredient.class,
            "item / item id / ingredient object / ingredient array", value, "unsupported ingredient value");
    }

    // ===================== Object dispatch =====================

    private static Ingredient fromObject(Value value) {
        // Combinations and predicates take precedence over simple fields
        if (value.hasMember("filter")) {
            Value fn = value.getMember("filter");
            if (!fn.canExecute()) {
                throw new ValueConversionException(Ingredient.class,
                    "{ filter: (item)=>boolean }", value, "'filter' must be a function");
            }
            return ingredientOfHolders(new PredicateHolderSet<>(
                ITEM_LOOKUP, fn,
                holder -> new ItemStack(holder, 1, DataComponentPatch.EMPTY)));
        }
        if (value.hasMember("any")) return compound(value.getMember("any"));
        if (value.hasMember("all")) return intersection(value.getMember("all"));
        if (value.hasMember("not")) {
            return not(fromValue(value.getMember("not")));
        }
        if (value.hasMember("wildcard") && value.getMember("wildcard").asBoolean()) {
            return wildcard();
        }
        if (value.hasMember("mod")) {
            return ingredientOfHolders(new NamespaceHolderSet<>(ITEM_LOOKUP,
                value.getMember("mod").asString()));
        }
        if (value.hasMember("regex")) {
            return ingredientOfHolders(new RegexHolderSet<>(ITEM_LOOKUP,
                compiledRegex(value.getMember("regex").asString())));
        }
        if (value.hasMember("item")) return fromValue(value.getMember("item"));
        if (value.hasMember("tag")) {
            String tag = value.getMember("tag").asString();
            return fromString(tag.startsWith("#") ? tag : "#" + tag);
        }
        throw new ValueConversionException(Ingredient.class,
            "recognized field (item|tag|mod|regex|wildcard|filter|any|all|not)", value,
            "no recognized field in ingredient object");
    }

    private static Ingredient compound(Value value) {
        if (!value.hasArrayElements()) {
            throw new ValueConversionException(Ingredient.class, "ingredient array", value, "expected array");
        }
        List<Ingredient> list = new ArrayList<>();
        for (long i = 0; i < value.getArraySize(); i++) {
            Ingredient ing = fromValue(value.getArrayElement(i));
            if (!ing.isEmpty()) list.add(ing);
        }
        if (list.isEmpty()) return emptyIngredient();
        if (list.size() == 1) return list.get(0);
//? if neoforge {
        return new CompoundIngredient(list).toVanilla();
//?} else {
/*        // fabric has no CompoundIngredient: the expansion merge of combine (the neutral method below) is equivalent
        return combine(list);
*///?}
    }

    private static Ingredient intersection(Value value) {
        if (!value.hasArrayElements()) {
            throw new ValueConversionException(Ingredient.class, "ingredient array", value, "'all' must be an array");
        }
        Ingredient result = null;
        for (long i = 0; i < value.getArraySize(); i++) {
            Ingredient ing = fromValue(value.getArrayElement(i));
//? if neoforge {
            result = (result == null) ? ing : IntersectionIngredient.of(result, ing);
//?} else {
/*            result = (result == null) ? ing : intersectItems(result, ing);
*///?}
        }
        return result == null ? emptyIngredient() : result;
    }

    private static Ingredient ingredientOfHolders(HolderSet<Item> holders) {
        Item[] items = holders.stream().map(Holder::value).toArray(Item[]::new);
        return ingredientOfItems(items);
    }

    /// Takes a snapshot of registered items, excluding air.
    private static Ingredient allItemsSnapshot() {
//? if neoforge && <26.4 {
        return ingredientOfHolders(new AnyHolderSet<>(ITEM_LOOKUP));
//?} else {
/*        return ingredientOfItems(ITEM_LOOKUP.listElements().map(Holder::value)
                .filter(item -> item != Items.AIR).toArray(Item[]::new));
*///?}
    }

    /** Intersection of the match sets of two ingredients (a snapshot; the neoforge side uses IntersectionIngredient, see intersection). */
    @SuppressWarnings("deprecation")
    private static Ingredient intersectItems(Ingredient a, Ingredient b) {
        var set = b.items().map(Holder::value).collect(Collectors.toSet());
        return ingredientOfItems(a.items().map(Holder::value).filter(set::contains).toArray(Item[]::new));
    }

    // ===================== Legacy combine used by IngredientJS.or() (kept compatible) =====================

    public static Ingredient combine(List<Ingredient> alternatives) {
        List<Ingredient> present = alternatives.stream().filter(i -> i != null && !i.isEmpty()).toList();
        if (present.isEmpty()) return emptyIngredient();
        if (present.size() == 1) return present.getFirst();
        List<Holder<Item>> holders = new ArrayList<>();
        for (Ingredient ingredient : present) {
            // Unlike getValues(), items() expands custom ingredients.
            @SuppressWarnings("deprecation")
            List<Holder<Item>> expanded = ingredient.items().toList();
            holders.addAll(expanded);
        }
        if (holders.isEmpty()) return emptyIngredient();
        return ingredientOfItems(holders.stream().map(Holder::value).toArray(Item[]::new));
    }

    private static String normalizeRaw(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new ValueConversionException(Ingredient.class, "non-blank string", raw,
                "ingredient id cannot be empty");
        }
        return raw.trim();
    }
}

