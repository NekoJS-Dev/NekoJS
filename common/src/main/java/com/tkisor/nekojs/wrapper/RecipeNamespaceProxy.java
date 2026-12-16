package com.tkisor.nekojs.wrapper;

import com.tkisor.nekojs.api.annotation.CalledByDynamicCode;
import com.tkisor.nekojs.api.annotation.Doc;
import com.tkisor.nekojs.api.annotation.Param;
import com.tkisor.nekojs.api.annotation.Return;
import com.tkisor.nekojs.api.recipe.RecipeBuilder;
import com.tkisor.nekojs.api.recipe.RecipeSchemaHost;
import com.tkisor.nekojs.api.recipe.definition.RecipeTypeDefinition;
import com.tkisor.nekojs.api.recipe.definition.RecipeTypeDefinitionRegistry;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import graal.graalvm.polyglot.Value;
import graal.graalvm.polyglot.proxy.ProxyExecutable;
import graal.graalvm.polyglot.proxy.ProxyObject;

import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;

/// Resolves recipe types within a namespace. An explicitly unsupported profile takes
/// precedence over any handler and throws when invoked. Otherwise, resolution tries a
/// matching handler overload, a schema builder, then raw JSON, in that order.
///
/// [RecipeSchemaHost] handles platform-specific ingredient and stack conversions.
@Doc("Recipe namespace proxy: resolves member access to a handler method, a schema builder, or raw JSON fallback.")
final class RecipeNamespaceProxy implements ProxyObject {
    private final RecipeSchemaHost host;
    private final String namespace;
    private final Object handler;
    private final Map<String, List<Method>> handlerMethods;
    private final Supplier<RecipeTypeDefinitionRegistry> definitionsSupplier;
    private final Predicate<RecipeTypeDefinition> preserveRawJson;

    RecipeNamespaceProxy(RecipeSchemaHost host, String namespace, Object handler,
                         RecipeTypeDefinitionRegistry definitions) {
        this(host, namespace, handler, () -> definitions == null ? RecipeTypeDefinitionRegistry.EMPTY : definitions);
    }

    /// Creates a namespace proxy that resolves schema definitions dynamically from `definitionsSupplier`,
    /// so schemas registered later in the same recipe event are immediately visible through cached proxies.
    public RecipeNamespaceProxy(RecipeSchemaHost host, String namespace, Object handler,
                                Supplier<RecipeTypeDefinitionRegistry> definitionsSupplier) {
        this(host, namespace, handler, definitionsSupplier, ignored -> false);
    }

    RecipeNamespaceProxy(RecipeSchemaHost host, String namespace, Object handler,
                         Supplier<RecipeTypeDefinitionRegistry> definitionsSupplier,
                         Predicate<RecipeTypeDefinition> preserveRawJson) {
        this.preserveRawJson = preserveRawJson;
        this.host = host;
        this.namespace = namespace;
        this.handler = handler;
        this.definitionsSupplier = definitionsSupplier == null
                ? () -> RecipeTypeDefinitionRegistry.EMPTY
                : definitionsSupplier;
        this.handlerMethods = handler != null ? RecipeReflectionUtil.reflectMethods(handler) : Map.of();
    }

    private RecipeTypeDefinitionRegistry definitions() {
        RecipeTypeDefinitionRegistry current = definitionsSupplier.get();
        return current == null ? RecipeTypeDefinitionRegistry.EMPTY : current;
    }

    // ==================== ProxyObject (GraalVM interop) ====================

    /// Returns a callable even for unsupported profiles; the call itself reports the error.
    @Override @CalledByDynamicCode
    @Doc("Resolves a recipe type name to a callable, trying handler first, then schema, then raw JSON fallback.")
    @Param(name = "type", value = "recipe type path within the namespace, e.g. 'shaped' in 'minecraft:shaped'")
    @Return("an executable for the resolved layer; never null (fallback accepts any name)")
    public Object getMember(String type) {
        RecipeTypeDefinition known = definitions().get(namespace, type);
        if (known != null && known.unsupportedReason() != null) return schemaExecutable(known);
        List<Method> methods = handlerMethods.get(type);
        if (methods != null) {
            return handlerExecutable(type, methods);
        }

        if (known != null) {
            return schemaExecutable(known);
        }

        return fallbackExecutable(type);
    }

    /// Handler method names plus schema type names; fallback names are unbounded and not listed.
    @Override @CalledByDynamicCode
    @Doc("Lists handler method names and schema type names in this namespace.")
    @Return("array of known recipe type names; raw JSON fallback names are not enumerable")
    public Object getMemberKeys() {
        Set<String> keys = new LinkedHashSet<>(handlerMethods.keySet());
        keys.addAll(definitions().types(namespace));
        return keys.toArray(String[]::new);
    }

    @Override
    @Doc("Always true: unknown names still resolve through the raw JSON fallback.")
    public boolean hasMember(String key) {
        return true;
    }

    @Override
    @Doc("Throws: the recipe namespace proxy is read-only.")
    public void putMember(String key, Value value) {
        throw new UnsupportedOperationException("Recipe namespace is read-only");
    }

    // ==================== Handler dispatch ====================

    /// Builds the executable that invokes the first arity/convertibility-matching handler overload,
    /// falling back to schema or raw JSON when no overload fits.
    private ProxyExecutable handlerExecutable(String type, List<Method> methods) {
        return args -> {
            for (Method m : methods) {
                Object[] converted = RecipeReflectionUtil.convertArgs(m, args, m.getParameterCount());
                if (converted == null) continue;
                return RecipeReflectionUtil.invoke(m, handler, converted);
            }
            // No handler overload accepts these arguments; try schema, then raw JSON.
            RecipeTypeDefinition def = definitions().get(namespace, type);
            if (def != null) return schemaExecutable(def).execute(args);
            return fallbackExecutable(type).execute(args);
        };
    }

    // ==================== Schema dispatch ====================

    /** Builds the executable that maps constructor/named-object arguments onto a
     *  {@link SchemaRecipeBuilder} for the given schema definition. */
    private ProxyExecutable schemaExecutable(RecipeTypeDefinition def) {
        return args -> {
            if (def.unsupportedReason() != null) {
                throw new UnsupportedOperationException("[NEKO-5211] Recipe profile " + def.key()
                        + " is unsupported: " + def.unsupportedReason());
            }
            // Keep existing one-object recipes intact, including custom ingredient encodings,
            // extension fields and their original generated ID prefix.
            if (args.length == 1 && preserveRawJson.test(def)
                    && args[0].hasMembers() && !args[0].hasArrayElements()) {
                return fallbackExecutable(def.name()).execute(args);
            }
            ResolvedArgs resolved = resolveArgs(def, args);
            if (def.requiresPreparedFields()) {
                return SchemaRecipeBuilder.createPrepared(def, host, resolved.values(), resolved.constants());
            }
            RecipeBuilder builder = host.builder(def.type(), def.prefix());
            return new SchemaRecipeBuilder(builder, def, host, resolved.values());
        };
    }

    /** Maps call arguments to schema field names: a single object with matching fields
     *  is treated as named-object construction, otherwise a positional constructor of
     *  the same arity is used; throws when neither fits. */
    private record ResolvedArgs(Map<String, Value> values, Map<String, JsonElement> constants) {}

    private ResolvedArgs resolveArgs(RecipeTypeDefinition def, Value[] args) {
        int supplied = args.length;
        // Graal reports both null and undefined as null-like; only undefined denotes omission.
        while (supplied > 0 && args[supplied - 1].isNull()
                && "undefined".equals(args[supplied - 1].toString())) supplied--;
        if (supplied == 1 && args[0].hasMembers() && hasNamedField(def, args[0])) {
            Map<String, Value> values = new LinkedHashMap<>();
            Set<String> names = new LinkedHashSet<>(def.fields().keySet());
            names.addAll(def.fieldAliases().keySet());
            for (String name : names) {
                if (!args[0].hasMember(name)) continue;
                String field = def.fieldAliases().getOrDefault(name, name);
                if (values.containsKey(field)) {
                    throw new IllegalArgumentException("[NEKO-5212] Multiple named arguments target field '"
                            + field + "' for " + def.key());
                }
                values.put(field, args[0].getMember(name));
            }
            return new ResolvedArgs(values, Map.of());
        }
        for (List<String> ctor : def.constructors()) {
            if (ctor.size() == supplied) {
                Map<String, Value> values = new LinkedHashMap<>();
                for (int i = 0; i < ctor.size(); i++) values.put(ctor.get(i), args[i]);
                return new ResolvedArgs(values, def.constructorOverrides().getOrDefault(ctor, Map.of()));
            }
        }
        StringBuilder msg = new StringBuilder("[NEKO-5214] No constructor for " + def.key() + " accepts " + args.length + " args.\n");
        msg.append("Available: ");
        for (List<String> c : def.constructors()) msg.append("(").append(String.join(", ", c)).append(") ");
        msg.append("or named object: { ").append(String.join(", ", def.fields().keySet())).append(" }");
        throw new IllegalArgumentException(msg.toString());
    }

    /** True when the JS value exposes at least one member named like a schema field. */
    private static boolean hasNamedField(RecipeTypeDefinition def, Value value) {
        for (String field : def.fields().keySet()) {
            if (value.hasMember(field)) return true;
        }
        for (String alias : def.fieldAliases().keySet()) {
            if (value.hasMember(alias)) return true;
        }
        return false;
    }

    // ==================== Raw JSON fallback ====================

    /** Builds the executable that turns a single JSON-like object argument into a raw
     *  custom recipe stamped with {@code namespace:recipeType}; returns null otherwise. */
    private ProxyExecutable fallbackExecutable(String recipeType) {
        return args -> {
            if (args.length == 1 && args[0].hasMembers()) {
                JsonElement converted = host.toJson(args[0]);
                if (converted.isJsonObject()) {
                    JsonObject json = converted.getAsJsonObject();
                    json.addProperty("type", namespace + ":" + recipeType);
                    return host.custom(json);
                }
            }
            return null;
        };
    }

}
