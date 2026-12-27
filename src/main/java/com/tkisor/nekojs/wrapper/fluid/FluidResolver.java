//? if neoforge {
package com.tkisor.nekojs.wrapper.fluid;

import com.tkisor.nekojs.api.data.NekoId;
import com.tkisor.nekojs.api.data.ValueConversionException;
import com.tkisor.nekojs.holder.NamespaceHolderSet;
import com.tkisor.nekojs.holder.PredicateHolderSet;
import com.tkisor.nekojs.holder.RegexHolderSet;
import com.tkisor.nekojs.wrapper.FluidAmounts;
import graal.graalvm.polyglot.Value;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.HolderSet;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.crafting.CompoundFluidIngredient;
import net.neoforged.neoforge.fluids.crafting.DifferenceFluidIngredient;
import net.neoforged.neoforge.fluids.crafting.FluidIngredient;
import net.neoforged.neoforge.fluids.crafting.IntersectionFluidIngredient;
import net.neoforged.neoforge.fluids.crafting.SizedFluidIngredient;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;

public final class FluidResolver {
    private FluidResolver() {}

    /** The 26.x DefaultedRegistry has no asLookup(); the lookup comes from the vanilla RegistryAccess. */
    private static final HolderLookup.RegistryLookup<Fluid> FLUID_LOOKUP =
        RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY).lookupOrThrow(Registries.FLUID);

    /// Reuses compiled patterns by script-supplied source. Invalid patterns throw
    /// `PatternSyntaxException` and are not cached.
    private static final Map<String, Pattern> REGEX_CACHE = new ConcurrentHashMap<>();

    private static Pattern compiledRegex(String regex) {
        Pattern cached = REGEX_CACHE.get(regex);
        if (cached == null) {
            cached = Pattern.compile(regex);
            REGEX_CACHE.put(regex, cached);
        }
        return cached;
    }

    // ===================== FluidStack (a concrete stack: no tag/wildcard/namespace/regex) =====================

    public static FluidStack stackFromString(String raw) {
        FluidInput input = FluidInput.parse(normalizeRaw(raw));
        String s = input.selector();
        char c = s.charAt(0);
        if (c == '*' || c == '@' || c == '/' || c == '#') {
            throw new ValueConversionException(FluidStack.class,
                "fluid id (no tag/mod/regex/wildcard prefix)", s,
                "FluidStack cannot be created from '" + c + "' syntax; use FluidIngredient instead");
        }
        return stackFromFluid(getFluid(s), input.amount());
    }

    public static FluidStack stackFromFluid(Fluid fluid) {
        return stackFromFluid(fluid, FluidAmounts.BUCKET);
    }

    public static FluidStack stackFromFluid(Fluid fluid, int amount) {
        if (fluid == Fluids.EMPTY || amount <= 0) return FluidStack.EMPTY;
//? if >=26 {
        // builtInRegistryHolder is deprecated: wrap an equivalent holder from the registry
        return new FluidStack(BuiltInRegistries.FLUID.wrapAsHolder(fluid), amount);
//?} else {
        /*return new FluidStack(fluid, amount);
*///?}
    }

    public static FluidStack stackFromValue(Value value) {
        if (value == null || value.isNull()) return FluidStack.EMPTY;
        if (value.isString()) return stackFromString(value.asString());
        if (value.isHostObject()) {
            Object obj = value.asHostObject();
            if (obj instanceof FluidStack stack) return stack.copy();
            if (obj instanceof Fluid fluid) return stackFromFluid(fluid);
            if (obj instanceof NekoId id) return stackFromString(id.toString());
        }
        if (value.hasMembers()) {
            int amount = memberAmount(value, FluidAmounts.BUCKET);
            if (value.hasMember("fluid")) return stackFromFluid(getFluid(value.getMember("fluid").asString()), amount);
            if (value.hasMember("id")) return stackFromFluid(getFluid(value.getMember("id").asString()), amount);
            if (value.hasMember("tag")) {
                throw new ValueConversionException(FluidStack.class, "fluid stack (no 'tag')", value,
                    "FluidStack cannot be created from a tag");
            }
        }
        throw new ValueConversionException(FluidStack.class, "fluid / fluid id / fluid object", value,
            "unsupported fluid stack value");
    }

    // ===================== FluidIngredient =====================

    public static FluidIngredient ingredientFromString(String raw) {
        return ingredientFromSelector(FluidInput.parse(normalizeRaw(raw)).selector());
    }

    private static FluidIngredient ingredientFromSelector(String s) {
        char c = s.charAt(0);
        if (s.equals("*")) return allFluids();
        if (c == '@') return ingredientOfHolders(new NamespaceHolderSet<>(FLUID_LOOKUP, s.substring(1)));
        if (c == '/') {
            String body = (s.length() > 2 && s.charAt(s.length() - 1) == '/')
                ? s.substring(1, s.length() - 1) : s.substring(1);
            return ingredientOfHolders(new RegexHolderSet<>(FLUID_LOOKUP, compiledRegex(body)));
        }
        if (c == '#') return ingredientFromTag(normalizeFluidTagId(s));
        return ingredientFromFluid(getFluid(s));
    }

    public static FluidIngredient ingredientFromFluid(Fluid fluid) {
        if (fluid == Fluids.EMPTY) {
            throw new ValueConversionException(FluidIngredient.class, "non-empty fluid", fluid,
                "empty fluid ingredients are not supported");
        }
        return FluidIngredient.of(fluid);
    }

    public static FluidIngredient ingredientFromStack(FluidStack stack) {
        if (stack.isEmpty()) {
            throw new ValueConversionException(FluidIngredient.class, "non-empty fluid stack", stack,
                "empty fluid ingredients are not supported");
        }
        return FluidIngredient.of(stack);
    }

    public static FluidIngredient ingredientFromValue(Value value) {
        if (value == null || value.isNull()) {
            throw new ValueConversionException(FluidIngredient.class, "non-null", value,
                "empty fluid ingredients are not supported");
        }
        if (value.isString()) return ingredientFromString(value.asString());
        if (value.isHostObject()) {
            Object obj = value.asHostObject();
            if (obj instanceof FluidIngredientJS wrapper) return wrapper.unwrap();
            if (obj instanceof FluidIngredient ingredient) return ingredient;
            if (obj instanceof SizedFluidIngredient sized) return sized.ingredient();
            if (obj instanceof FluidStack stack) return ingredientFromStack(stack);
            if (obj instanceof Fluid fluid) return ingredientFromFluid(fluid);
            if (obj instanceof NekoId id) return ingredientFromString(id.toString());
        }
        if (value.hasArrayElements()) return combineFluids(toIngredientList(value));
        if (value.hasMembers()) return fromFluidObject(value);
        throw new ValueConversionException(FluidIngredient.class,
            "fluid / fluid id / fluid ingredient object / array", value, "unsupported fluid ingredient value");
    }

    private static FluidIngredient fromFluidObject(Value value) {
        if (value.hasMember("ingredient")) return ingredientFromValue(value.getMember("ingredient"));
        if (value.hasMember("filter")) return filterFluids(value.getMember("filter"));
        if (value.hasMember("any")) return combineFluids(toIngredientList(value.getMember("any")));
        if (value.hasMember("all")) return intersectFluidIngredients(toIngredientList(value.getMember("all")));
        if (value.hasMember("not")) {
            return exceptFluidIngredients(allFluids(), ingredientFromValue(value.getMember("not")));
        }
        if (value.hasMember("wildcard") && value.getMember("wildcard").asBoolean()) return allFluids();
        if (value.hasMember("mod")) return ingredientOfHolders(new NamespaceHolderSet<>(
            FLUID_LOOKUP, value.getMember("mod").asString()));
        if (value.hasMember("regex")) return ingredientOfHolders(new RegexHolderSet<>(
            FLUID_LOOKUP, compiledRegex(value.getMember("regex").asString())));
        if (value.hasMember("fluid")) return ingredientFromString(value.getMember("fluid").asString());
        if (value.hasMember("id")) return ingredientFromString(value.getMember("id").asString());
        if (value.hasMember("tag")) {
            String tag = value.getMember("tag").asString();
            return ingredientFromString(tag.startsWith("#") ? tag : "#" + tag);
        }
        throw new ValueConversionException(FluidIngredient.class,
            "recognized field (ingredient|fluid|id|tag|mod|regex|wildcard|filter|any|all|not)", value,
            "no recognized field in fluid ingredient object");
    }

    // ===================== SizedFluidIngredient =====================

    public static SizedFluidIngredient sizedFromString(String raw) {
        FluidInput input = FluidInput.parse(normalizeRaw(raw));
        return sizedFromIngredient(ingredientFromSelector(input.selector()), input.amount());
    }

    public static SizedFluidIngredient sizedFromValue(Value value) {
        if (value == null || value.isNull()) {
            throw new ValueConversionException(SizedFluidIngredient.class, "non-null", value,
                "empty sized fluid ingredients are not supported");
        }
        if (value.isString()) return sizedFromString(value.asString());
        if (value.isHostObject()) {
            Object obj = value.asHostObject();
            if (obj instanceof SizedFluidIngredient sized) return sized;
            if (obj instanceof FluidIngredient ingredient) return sizedFromIngredient(ingredient, FluidAmounts.BUCKET);
            if (obj instanceof FluidIngredientJS wrapper) return sizedFromIngredient(wrapper.unwrap(), FluidAmounts.BUCKET);
            if (obj instanceof FluidStack stack) return SizedFluidIngredient.of(stack.getFluid(), stack.getAmount());
            if (obj instanceof Fluid fluid) return SizedFluidIngredient.of(fluid, FluidAmounts.BUCKET);
            if (obj instanceof NekoId id) return sizedFromString(id.toString());
        }
        if (value.hasMembers()) {
            int amount = memberAmount(value, FluidAmounts.BUCKET);
            return sizedFromIngredient(ingredientFromValue(value), amount);
        }
        throw new ValueConversionException(SizedFluidIngredient.class,
            "fluid / sized fluid ingredient object", value, "unsupported sized fluid ingredient value");
    }

    public static SizedFluidIngredient sizedFromIngredient(FluidIngredient ingredient, int amount) {
        if (amount <= 0) {
            throw new ValueConversionException(SizedFluidIngredient.class, "positive integer amount", amount,
                "fluid amount must be positive: " + amount);
        }
        return new SizedFluidIngredient(ingredient, amount);
    }

    // ===================== Legacy combine (FluidIngredientJS still uses it; kept compatible) =====================

    public static FluidIngredient combine(List<FluidIngredient> alternatives) {
        List<FluidIngredient> present = alternatives.stream().filter(i -> i != null).toList();
        if (present.isEmpty()) {
            throw new ValueConversionException(FluidIngredient.class, "non-empty list", alternatives,
                "no non-empty alternatives to combine");
        }
        if (present.size() == 1) return present.get(0);
        return combineFluids(present);
    }

    // ===================== Internal helpers =====================

    private static FluidIngredient ingredientFromTag(String tagId) {
        Identifier id = Identifier.parse(tagId);
        TagKey<Fluid> tagKey = TagKey.create(Registries.FLUID, id);
//? if >=26 {
        var tag = BuiltInRegistries.FLUID.get(tagKey);
        if (tag.isEmpty()) {
            throw new ValueConversionException(FluidIngredient.class, "existing fluid tag", "#" + tagId,
                "fluid tag not found: #" + tagId);
        }
        return FluidIngredient.of(tag.get());
//?} else {
        /*var tagSet = BuiltInRegistries.FLUID.getTag(tagKey);
        if (tagSet.isEmpty()) {
            throw new ValueConversionException(FluidIngredient.class, "existing fluid tag", "#" + tagId,
                "fluid tag not found: #" + tagId);
        }
        return ingredientOfHolders(tagSet.get());
*///?}
    }

    private static FluidIngredient ingredientOfHolders(HolderSet<Fluid> holders) {
        return ingredientOfFluids(holders.stream().map(Holder::value));
    }

    private static FluidIngredient allFluids() {
        return ingredientOfFluids(FLUID_LOOKUP.listElements().map(Holder::value));
    }

    private static FluidIngredient ingredientOfFluids(Stream<Fluid> matches) {
        Fluid[] fluids = matches.filter(fluid -> fluid != Fluids.EMPTY).toArray(Fluid[]::new);
        if (fluids.length == 0) {
            throw new ValueConversionException(FluidIngredient.class, "at least one non-empty fluid", fluids,
                "[NEKO-5011] Fluid selector matched no usable fluids.");
        }
        return FluidIngredient.of(fluids);
    }

    private static FluidIngredient filterFluids(Value fn) {
        if (!fn.canExecute()) {
            throw new ValueConversionException(FluidIngredient.class,
                "{ filter: (fluid)=>boolean }", fn, "'filter' must be a function");
        }
        return ingredientOfHolders(new PredicateHolderSet<>(
            FLUID_LOOKUP, fn,
//? if >=26 {
            holder -> new FluidStack(holder, FluidAmounts.BUCKET)));
//?} else {
            /*holder -> new FluidStack(holder.value(), FluidAmounts.BUCKET)));
*///?}
    }

    private static FluidIngredient combineFluids(List<FluidIngredient> ings) {
        if (ings.isEmpty()) {
            throw new ValueConversionException(FluidIngredient.class, "non-empty fluid array", ings,
                "combined fluid ingredient is empty");
        }
        return requireMatches(CompoundFluidIngredient.of(ings));
    }

    private static FluidIngredient intersectFluidIngredients(List<FluidIngredient> ings) {
        if (ings.isEmpty()) {
            throw new ValueConversionException(FluidIngredient.class, "non-empty 'all' array", ings,
                "'all' array is empty");
        }
        return requireMatches(IntersectionFluidIngredient.of(ings.toArray(FluidIngredient[]::new)));
    }

    private static FluidIngredient exceptFluidIngredients(FluidIngredient base, FluidIngredient sub) {
        return requireMatches(DifferenceFluidIngredient.of(base, sub));
    }

    private static List<FluidIngredient> toIngredientList(Value arr) {
        if (!arr.hasArrayElements()) {
            throw new ValueConversionException(FluidIngredient.class, "fluid ingredient array", arr, "expected array");
        }
        List<FluidIngredient> list = new ArrayList<>();
        for (long i = 0; i < arr.getArraySize(); i++) list.add(ingredientFromValue(arr.getArrayElement(i)));
        return list;
    }

    // Non-simple ingredients can accept component variants absent from their display list.
    private static FluidIngredient requireMatches(FluidIngredient ingredient) {
        if (!ingredient.isSimple()) return ingredient;
//? if >=26 {
        if (!ingredient.fluids().isEmpty()) return ingredient;
//?} else {
        /*if (ingredient.getStacks().length > 0) return ingredient;
*///?}
        throw new ValueConversionException(FluidIngredient.class, "non-empty fluid selection", ingredient,
            "[NEKO-5011] Combined fluid ingredient matched no usable fluids.");
    }

    public static Fluid getFluid(String raw) {
        Identifier id = Identifier.tryParse(normalizeFluidId(raw));
        if (id == null) {
            throw new ValueConversionException(FluidIngredient.class, "valid fluid id", raw, "invalid fluid id: " + raw);
        }
//? if >=26 {
        Fluid fluid = BuiltInRegistries.FLUID.getValue(id);
//?} else {
        /*Fluid fluid = BuiltInRegistries.FLUID.getOptional(id).orElse(Fluids.EMPTY);
*///?}
        if (fluid == Fluids.EMPTY && !id.getPath().equals("empty")) {
            throw new ValueConversionException(FluidIngredient.class, "registered fluid id", id, "fluid not found: " + id);
        }
        return fluid;
    }

    public static String normalizeFluidId(String raw) {
        String id = normalizeRaw(raw);
        if (id.startsWith("#")) {
            throw new ValueConversionException(FluidIngredient.class, "fluid id (no '#' prefix)", raw,
                "expected fluid id but got tag id");
        }
        return id.contains(":") ? id : "minecraft:" + id;
    }

    public static String normalizeFluidTagId(String raw) {
        String id = normalizeRaw(raw);
        String tag = id.startsWith("#") ? id.substring(1) : id;
        return tag.contains(":") ? tag : "minecraft:" + tag;
    }

    private static int memberAmount(Value value, int fallback) {
        if (!value.hasMember("amount")) return fallback;
        Value amount = value.getMember("amount");
        if (!amount.isNumber() || !amount.fitsInInt()) {
            throw new ValueConversionException(FluidIngredient.class, "integer amount", amount,
                "fluid amount must be an integer");
        }
        int parsed = amount.asInt();
        if (parsed <= 0) {
            throw new ValueConversionException(FluidIngredient.class, "positive integer amount", parsed,
                "fluid amount must be positive: " + parsed);
        }
        return parsed;
    }

    private static String normalizeRaw(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new ValueConversionException(FluidIngredient.class, "non-blank string", raw,
                "fluid id cannot be empty");
        }
        return raw.trim();
    }

}
//?}
