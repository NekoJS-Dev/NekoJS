package com.tkisor.nekujs.recipe.schema;

import static com.tkisor.nekojs.api.AdapterInputShape.*;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.JsonOps;
import com.tkisor.nekojs.api.AdapterInputShape;
import com.tkisor.nekojs.api.recipe.RecipeBuilder;
import com.tkisor.nekojs.api.recipe.RecipeBuilderSession;
import com.tkisor.nekojs.api.recipe.RecipeExecutionFactory;
import com.tkisor.nekojs.api.recipe.RecipeSchemaHost;
import com.tkisor.nekojs.api.recipe.definition.*;
import com.tkisor.nekujs.recipe.value.LegacyRecipeComponents;
import com.tkisor.nekujs.recipe.value.LegacyRecipeInputTypes;
import dev.latvian.mods.kubejs.recipe.RecipeKey;
import dev.latvian.mods.kubejs.recipe.component.ListRecipeComponent;
import dev.latvian.mods.kubejs.recipe.component.RecipeComponent;
import dev.latvian.mods.kubejs.recipe.schema.*;
import graal.graalvm.polyglot.Value;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.HolderLookup;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.common.crafting.SizedIngredient;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.crafting.SizedFluidIngredient;
import com.google.gson.JsonArray;
import dev.latvian.mods.rhino.Context;
import dev.latvian.mods.rhino.type.TypeInfo;
import java.util.Arrays;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.TagKey;
import net.minecraft.util.StringRepresentable;

/** Compiles original Java schema metadata to the same native profiles used by resource schemas. */
public final class ProgrammaticRecipeSchemas {
    private ProgrammaticRecipeSchemas() { }

    public static Map<String, RecipeTypeDefinition> compile(RecipeSchemaStorage storage) {
        var result = new LinkedHashMap<String, RecipeTypeDefinition>();
        storage.programmaticSchemas().forEach((id, schema) -> {
            RecipeTypeDefinition definition = compile(id, schema, storage);
            result.put(definition.key(), definition);
        });
        return Map.copyOf(result);
    }

    private static RecipeTypeDefinition compile(ResourceLocation id, RecipeSchema schema, RecipeSchemaStorage storage) {
        if (!schema.keyOverrides.isEmpty()) throw new UnsupportedOperationException(
                "[NEKO-5347] Forced programmatic constructor overrides are not supported: " + id);
        var type = new RecipeSchemaType(new RecipeNamespace(storage, id.getNamespace()), id, schema);
        var fields = new LinkedHashMap<String, RecipeFieldDefinition>();
        var aliases = new LinkedHashMap<String, String>();
        var functions = new LinkedHashMap<String, String>();
        for (RecipeKey<?> key : schema.keys) {
            Object defaultValue = key.optional == null ? null : key.optional.getDefaultValue(type);
            JsonElement encodedDefault = defaultValue == null ? null : encodeDefault(key, defaultValue, storage);
            fields.put(key.name, new RecipeFieldDefinition(key.name, key.name, RecipeFieldKind.JSON, false,
                    key.optional(), encodedDefault, RecipeFieldRole.valueOf(key.role.name()),
                    codec(key.component, storage), key.alwaysWrite));
            for (String name : key.names) {
                if (!name.equals(key.name) && aliases.putIfAbsent(name, key.name) != null) {
                    throw new IllegalArgumentException("[NEKO-5337] Duplicate programmatic recipe field alias: " + id + "." + name);
                }
            }
            for (String name : key.getValidFunctionNames()) {
                if (functions.putIfAbsent(name, key.name) != null) {
                    throw new IllegalArgumentException("[NEKO-5338] Duplicate programmatic recipe field function: " + id + "." + name);
                }
            }
        }
        var constructors = new ArrayList<List<String>>();
        for (int count = schema.minRequiredArguments(); count <= schema.includedKeys.size(); count++) {
            constructors.add(schema.includedKeys.subList(0, count).stream().map(key -> key.name).toList());
        }
        RecipeExecutionFactory execution = schema.recipeFactory == KubeRecipeFactory.DEFAULT ? null : new RecipeExecutionFactory() {
            @Override public Object create(RecipeBuilder builder, RecipeSchemaHost host, RecipeBuilderSession session) {
                var target = schema.recipeFactory.factory().get();
                if (!exposedType().isInstance(target)) throw new IllegalStateException("[NEKO-5339] Recipe factory returned an incompatible fluent target: " + id);
                target.attach(type, builder, host, session);
                return target;
            }
            @Override public Class<?> exposedType() { return schema.recipeFactory.recipeType().asClass(); }
        };
        return new RecipeTypeDefinition(id.getNamespace(), id.getPath(), type.serializerType, null, constructors,
                fields, List.of(), aliases, Map.of(), Map.of(), null, functions, execution);
    }

    @SuppressWarnings("unchecked")
    private static <T> JsonElement encodeDefault(RecipeKey<T> key, Object value, RecipeSchemaStorage storage) {
        return key.codec.encodeStart(storage.registries().json(), (T) value).getOrThrow(message ->
                new IllegalArgumentException("[NEKO-5340] Programmatic default encode failed: " + key.name + ": " + message));
    }

    @FunctionalInterface
    private interface FieldInput {
        JsonElement encode(Value value, RecipeSchemaHost host, DynamicOps<JsonElement> ops);
    }

    @SuppressWarnings("unchecked")
    private static <T> RecipeFieldValueCodec codec(RecipeComponent<T> component, RecipeSchemaStorage storage) {
        TypeInfo info = component.typeInfo();
        Class<?> raw = info instanceof TypeInfo.UnionTypeInfo union
                ? union.alternatives().getFirst().asClass() : info.asClass();
        String nativeName = nativeType(raw);
        AdapterInputShape input;
        FieldInput convert;
        if (component instanceof ListRecipeComponent<?> list) {
            var element = codec(list.component(), storage);
            var shape = element.inputShape();
            input = list.canWriteSelf() ? union(shape, arrayOf(shape)) : arrayOf(shape);
            convert = (value, host, ops) -> encodeList(list, element, value, host);
        } else if (nativeName != null) {
            var nativeCodec = new LegacyRecipeComponents(storage, storage.registries()).resolve(new JsonPrimitive(nativeName));
            input = nativeCodec.inputShape();
            convert = (value, host, ops) -> nativeCodec.encoder().encode(value, host);
        } else if (info instanceof TypeInfo.UnionTypeInfo union
                && union.alternatives().stream().anyMatch(type -> type.asClass() == ItemStack.class)) {
            input = union(host(raw), host(ItemStack.class),
                    union(string(), object(Slot.req("id", string()), Slot.opt("count", number()))));
            convert = (value, host, ops) -> {
                JsonElement itemJson = host.encodeField(RecipeFieldKind.ITEM_STACK, value);
                ItemStack stack = ItemStack.CODEC.parse(ops, itemJson).getOrThrow(message ->
                        new IllegalArgumentException("[NEKO-5346] Item component decode failed: " + message));
                return encode(component, ops, component.wrap(Context::new, stack));
            };
        } else {
            input = scalarShape(raw);
            boolean hostOnly = input instanceof AdapterInputShape.HostValue;
            convert = (value, host, ops) -> {
                if (hostOnly) throw new IllegalArgumentException("[NEKO-5345] Component requires its original typed host value: " + component);
                return encodeScalar(raw, value, host);
            };
        }
        return new RecipeFieldValueCodec(input, LegacyRecipeInputTypes.of(info), (value, host) -> {
            var registries = (HolderLookup.Provider) host.registryAccess();
            var ops = registries.createSerializationContext(JsonOps.INSTANCE);
            Object object = value.isHostObject() ? value.asHostObject() : null;
            JsonElement json = raw.isInstance(object)
                    ? encode(component, ops, (T) object) : convert.encode(value, host, ops);
            T decoded = component.codec().parse(ops, json).getOrThrow(message ->
                    new IllegalArgumentException("[NEKO-5346] Programmatic component decode failed: " + message));
            return encode(component, ops, decoded);
        });
    }

    private static AdapterInputShape scalarShape(Class<?> raw) {
        if (raw == Boolean.class || raw == boolean.class) return bool();
        if (Number.class.isAssignableFrom(raw) || raw.isPrimitive() && raw != char.class) return number();
        if (raw == String.class) return string();
        if (raw.isEnum()) {
            AdapterInputShape[] names = Arrays.stream(raw.getEnumConstants())
                    .map(value -> literal(value instanceof StringRepresentable named
                            ? named.getSerializedName() : ((Enum<?>) value).name()))
                    .toArray(AdapterInputShape[]::new);
            return union(host(raw), new AdapterInputShape.UnionValue(List.of(names)));
        }
        if (raw == Block.class) return union(host(raw), string());
        if (raw == TagKey.class || raw == ResourceKey.class
                || raw == Holder.class) return union(host(raw), string());
        // Unknown components accept their exact original host value, not fabricated structural coercions.
        return host(raw);
    }

    private static String nativeType(Class<?> raw) {
        if (raw == ItemStack.class) return "item_stack";
        if (raw == Ingredient.class) return "ingredient";
        if (raw == SizedIngredient.class) return "flat_sized_ingredient";
        if (raw == FluidStack.class) return "fluid_stack";
        if (raw == SizedFluidIngredient.class) return "flat_sized_fluid_ingredient";
        return null;
    }

    private static JsonArray encodeList(ListRecipeComponent<?> list, RecipeFieldValueCodec element,
                                        Value value, RecipeSchemaHost host) {
        var array = new JsonArray();
        if (value.hasArrayElements()) {
            for (long index = 0; index < value.getArraySize(); index++) {
                array.add(element.encoder().encode(value.getArrayElement(index), host));
            }
        } else if (list.canWriteSelf()) array.add(element.encoder().encode(value, host));
        else throw new IllegalArgumentException("[NEKO-5343] Recipe component requires an array: " + list);
        return array;
    }

    private static JsonElement encodeScalar(Class<?> raw, Value value, RecipeSchemaHost host) {
        if (raw == Block.class && value.isString()) return new JsonPrimitive(value.asString());
        if (raw == TagKey.class && value.isString()) return new JsonPrimitive(value.asString().replaceFirst("^#", ""));
        if (raw == Integer.class || raw == int.class || raw == Long.class || raw == long.class) {
            if (!value.isNumber() || !value.fitsInLong() || Math.abs(value.asDouble()) > 9_007_199_254_740_991D) {
                throw new IllegalArgumentException("[NEKO-5344] Recipe number must be an exact safe integer");
            }
            if ((raw == Integer.class || raw == int.class) && !value.fitsInInt()) {
                throw new IllegalArgumentException("[NEKO-5344] Recipe number is outside integer bounds");
            }
        }
        return host.toJson(value);
    }

    private static <T> JsonElement encode(RecipeComponent<T> component, DynamicOps<JsonElement> ops, T value) {
        return component.codec().encodeStart(ops, value).getOrThrow(message ->
                new IllegalArgumentException("[NEKO-5342] Programmatic component encode failed: " + message));
    }
}
