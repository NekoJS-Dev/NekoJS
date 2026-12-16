package com.tkisor.nekojs.api.recipe.definition;

import com.google.gson.JsonElement;
import com.mojang.serialization.Codec;
import com.mojang.serialization.Decoder;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.MapDecoder;
import com.mojang.serialization.codecs.FieldDecoder;
import com.mojang.serialization.codecs.ListCodec;
import com.mojang.serialization.codecs.OptionalFieldCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.tkisor.nekojs.api.recipe.definition.RecipeSchemaAutoDiscovery.DiscoveredRecipeKey;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
//? if neoforge {
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.crafting.FluidIngredient;
import net.neoforged.neoforge.fluids.crafting.SizedFluidIngredient;
//?}

/// Infers the wire format of standard DFU record fields. Public keys own the order and
/// names. Only recognized decoder paths may refine them. Never invoke a mod's decode
/// function, default supplier or getter just to generate a method signature.
final class RecipeCodecIntrospector {
    private static final int MAX_DEPTH = 32;
    private static final int MAX_NODES = 512;
    private static final Pattern SIMPLE_NAME = Pattern.compile("[a-zA-Z_][a-zA-Z0-9_]*");

    private final boolean registered;
    private final Set<Object> visited = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<String, DiscoveredRecipeKey> evidence = new LinkedHashMap<>();

    private RecipeCodecIntrospector(boolean registered) {
        this.registered = registered;
    }

    static boolean simpleName(String name) {
        return SIMPLE_NAME.matcher(name).matches();
    }

    static List<DiscoveredRecipeKey> inspect(MapCodec<?> codec) {
        return new RecipeCodecIntrospector(false).fields(codec);
    }

    static List<DiscoveredRecipeKey> inspectRegistered(MapCodec<?> codec) {
        return new RecipeCodecIntrospector(true).fields(codec);
    }

    private List<DiscoveredRecipeKey> fields(MapCodec<?> codec) {
        Map<String, DiscoveredRecipeKey> result = new LinkedHashMap<>();
        try (var stream = codec.keys(JsonOps.INSTANCE)) {
            var iterator = stream.iterator();
            for (int count = 0; iterator.hasNext(); count++) {
                if (count >= MAX_NODES) return List.of();
                JsonElement key = iterator.next();
                if (!key.isJsonPrimitive() || !key.getAsJsonPrimitive().isString()) return List.of();
                String name = key.getAsString();
                // A dotted key is a literal codec key but a nested path in the schema API.
                if (name.equals("type") || name.equals("constructor") || name.equals("__proto__")
                        || !simpleName(name)) return List.of();
                result.putIfAbsent(name, DiscoveredRecipeKey.optional(name, RecipeFieldKind.JSON));
            }
        }
        if (result.isEmpty()) return List.of();
        try {
            visit(codec, 0);
            result.replaceAll((name, fallback) -> evidence.getOrDefault(name, fallback));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            // DFU layouts and module visibility can change. Retain the entire public signature.
        }
        return List.copyOf(result.values());
    }

    private void visit(Object node, int depth) throws IllegalAccessException {
        if (node == null || !visited.add(node)) return;
        if (depth > MAX_DEPTH || visited.size() > MAX_NODES) {
            throw new IllegalStateException("Recipe codec traversal limit exceeded");
        }
        var type = node.getClass();
        if (type == FieldDecoder.class || type == OptionalFieldCodec.class) {
            String name;
            try (var keys = ((MapDecoder<?>) node).keys(JsonOps.INSTANCE)) {
                name = keys.findFirst().orElseThrow().getAsString();
            }
            var key = field(name, type == OptionalFieldCodec.class, onlyDecoder(node));
            evidence.merge(name, key, (a, b) -> a.equals(b) ? a
                    : DiscoveredRecipeKey.optional(name, RecipeFieldKind.JSON));
            return; // Nested fields belong to this value, not to the parent recipe.
        }
        for (Field field : CHILDREN.get(type)) visit(field.get(node), depth + 1);
    }

    private DiscoveredRecipeKey field(String name, boolean optional, Object value) throws IllegalAccessException {
        boolean list = false;
        for (int depth = 0; depth < MAX_DEPTH && value != null; depth++) {
            RecipeFieldKind kind = knownKind(value);
            if (kind != null) return new DiscoveredRecipeKey(name, kind, optional, list);
            if (value instanceof ListCodec<?> elements) {
                if (list) break;
                list = true;
                value = elements.elementCodec();
            } else {
                value = onlyDecoder(value);
            }
        }
        return new DiscoveredRecipeKey(name, RecipeFieldKind.JSON, optional, list);
    }

    private RecipeFieldKind knownKind(Object codec) {
        if (codec == Codec.STRING) return RecipeFieldKind.STRING;
        if (codec == Codec.BOOL) return RecipeFieldKind.BOOLEAN;
        if (codec == Codec.INT || codec == Codec.SHORT || codec == Codec.BYTE) return RecipeFieldKind.INT;
        if (codec == Codec.FLOAT || codec == Codec.DOUBLE) return RecipeFieldKind.NUMBER;
        if (!registered) return null;
        if (codec == Ingredient.CODEC) return RecipeFieldKind.INGREDIENT;
        if (codec == ItemStack.CODEC) return RecipeFieldKind.ITEM_STACK;
//? if neoforge {
        if (codec == FluidStack.CODEC) return RecipeFieldKind.FLUID_STACK;
        if (codec == FluidIngredient.CODEC) return RecipeFieldKind.FLUID_INGREDIENT;
//? if >=26 {
        if (codec == SizedFluidIngredient.CODEC) return RecipeFieldKind.SIZED_FLUID_INGREDIENT;
//?} else {
        //if (codec == SizedFluidIngredient.NESTED_CODEC) return RecipeFieldKind.SIZED_FLUID_INGREDIENT;
//?}
//?}
        return null;
    }

    private static Object onlyDecoder(Object node) throws IllegalAccessException {
        var children = CHILDREN.get(node.getClass());
        return children.size() == 1 ? children.getFirst().get(node) : null;
    }

    // DFU does not expose a visitor for these anonymous decoder captures. Read only
    // decoder links in known DFU implementations. No mod fields, synthetic field names,
    // anonymous class numbers, closures or encoders are needed.
    private static final ClassValue<List<Field>> CHILDREN = new ClassValue<>() {
        @Override
        protected List<Field> computeValue(Class<?> type) {
            if (!supported(type)) return List.of();
            var fields = new ArrayList<Field>();
            for (Field field : type.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers())) continue;
                Class<?> child = field.getType();
                if (child != RecordCodecBuilder.class && !MapDecoder.class.isAssignableFrom(child)
                        && !Decoder.class.isAssignableFrom(child)) continue;
                if (!field.trySetAccessible()) return List.of();
                fields.add(field);
            }
            return List.copyOf(fields);
        }
    };

    private static boolean supported(Class<?> type) {
        if (type == FieldDecoder.class || type == OptionalFieldCodec.class || type == RecordCodecBuilder.class) {
            return true;
        }
        var owner = type.getEnclosingClass();
        if (owner == RecordCodecBuilder.Instance.class) return true;
        if (owner == RecordCodecBuilder.class) {
            var method = type.getEnclosingMethod();
            return method != null && method.getName().equals("build");
        }
        if (owner != MapCodec.class && owner != MapDecoder.class && owner != Codec.class && owner != Decoder.class) {
            return false;
        }
        var method = type.getEnclosingMethod();
        if (method == null) return false;
        // orElse/mapResult, dispatch and either can change which fields are required.
        return switch (method.getName()) {
            case "of", "map", "flatMap", "withLifecycle" -> true;
            default -> false;
        };
    }
}
