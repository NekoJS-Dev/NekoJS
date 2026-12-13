package com.tkisor.nekojs.wrapper;

import com.google.gson.JsonElement;
import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.api.annotation.CalledByDynamicCode;
import com.tkisor.nekojs.api.annotation.Doc;
import com.tkisor.nekojs.api.annotation.Param;
import com.tkisor.nekojs.api.annotation.Return;
import com.tkisor.nekojs.api.recipe.RecipeBuilder;
import com.tkisor.nekojs.api.recipe.RecipeJsonValue;
import com.tkisor.nekojs.api.recipe.RecipeSchemaHost;
import com.tkisor.nekojs.api.recipe.definition.RecipeFieldDefinition;
import com.tkisor.nekojs.api.recipe.definition.RecipeTypeDefinition;
import graal.graalvm.polyglot.Value;
import graal.graalvm.polyglot.proxy.ProxyExecutable;
import graal.graalvm.polyglot.proxy.ProxyObject;

import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Collections;

/// Exposes the fluent setters in a [RecipeTypeDefinition] alongside the wrapped [RecipeBuilder].
/// Delegate methods take precedence to preserve side effects such as reindexing a recipe
/// when its ID changes. Use `setPath(field.path(), value)` to write a shadowed field.
@Doc("Schema-driven fluent recipe builder: each schema field becomes a chainable setter.")
final class SchemaRecipeBuilder implements ProxyObject {

    private final RecipeBuilder delegate;
    private final RecipeTypeDefinition def;
    private final RecipeSchemaHost host;
    private final Map<String, List<Method>> delegateMethods;
    private final Object executionTarget;
    private final Map<String, List<Method>> executionMethods;
    private final Map<String, String> fieldFunctions;
    private final Map<String, ProxyExecutable> memberCache;
    private final Set<String> allKeys;

    /// Applies the supplied field values and any defaults marked for writing to the delegate.
    SchemaRecipeBuilder(RecipeBuilder delegate, RecipeTypeDefinition def, RecipeSchemaHost host,
                        Map<String, Value> initialValues) {
        this(delegate, def, host, initialValues, null);
    }

    private SchemaRecipeBuilder(RecipeBuilder delegate, RecipeTypeDefinition def, RecipeSchemaHost host,
                                Map<String, Value> initialValues, Map<String, JsonElement> preparedValues) {
        this.delegate = delegate;
        this.def = def;
        this.host = host;
        this.delegateMethods = visibleMethods(delegate);

        if (preparedValues != null) {
            preparedValues.forEach((name, value) -> host.applyEncodedField(delegate, def.fields().get(name), value));
        } else {
            for (RecipeFieldDefinition field : def.fields().values()) {
                Value value = initialValues != null ? initialValues.get(field.name()) : null;
                if (value != null) {
                    host.applyField(delegate, field, value);
                } else if (field.defaultValue() != null && field.writeDefault()) {
                    delegate.setPath(field.path(), new RecipeJsonValue(field.defaultValue().deepCopy()));
                } else if (field.required()) {
                    throw new IllegalArgumentException("Missing required field '" + field.name() + "' for " + def.key());
                }
            }
        }

        this.fieldFunctions = new LinkedHashMap<>();
        if (def.fieldFunctions() == null) {
            def.fields().keySet().forEach(name -> fieldFunctions.put(name, name));
            fieldFunctions.putAll(def.fieldAliases());
        } else {
            fieldFunctions.putAll(def.fieldFunctions());
        }
        this.executionTarget = def.executionFactory() == null ? null
                : def.executionFactory().create(delegate, host, host.session(delegate));
        this.executionMethods = executionTarget == null ? Map.of() : visibleMethods(executionTarget);
        Set<String> keys = new LinkedHashSet<>(delegateMethods.keySet());
        keys.addAll(executionMethods.keySet());
        keys.addAll(fieldFunctions.keySet());
        keys.addAll(def.functions().keySet());
        this.allKeys = keys;
        this.memberCache = new LinkedHashMap<>();

        for (String field : fieldFunctions.keySet()) {
            if (delegateMethods.containsKey(field)) {
                NekoJS.LOGGER.debug("Schema field '{}' of {} is shadowed by a delegate method on {}; use setPath('{}', v) to write the field",
                        field, def.key(), delegate.getClass().getName(), field);
            }
        }
    }

    private static Map<String, List<Method>> visibleMethods(Object target) {
        Map<String, List<Method>> methods = RecipeReflectionUtil.reflectMethods(target);
        methods.values().forEach(overloads -> overloads.removeIf(RecipeReflectionUtil::isHiddenMethod));
        methods.entrySet().removeIf(entry -> entry.getValue().isEmpty());
        return methods;
    }

    /** Validate and encode an advanced constructor before the platform publishes its builder. */
    static SchemaRecipeBuilder createPrepared(RecipeTypeDefinition def, RecipeSchemaHost host,
                                              Map<String, Value> values, Map<String, JsonElement> constants) {
        Map<String, JsonElement> prepared = new LinkedHashMap<>();
        for (RecipeFieldDefinition field : def.fields().values()) {
            if (values.containsKey(field.name())) {
                JsonElement encoded = host.convertField(field, values.get(field.name()));
                if (encoded == null) {
                    throw new IllegalArgumentException("[NEKO-5215] Recipe encoder returned null for "
                            + def.key() + "." + field.name());
                }
                prepared.put(field.name(), encoded.deepCopy());
            } else if (field.defaultValue() != null) {
                if (field.writeDefault()) prepared.put(field.name(), field.defaultValue().deepCopy());
            } else if (field.required() && !constants.containsKey(field.name())) {
                throw new IllegalArgumentException("[NEKO-5213] Missing required field '" + field.name()
                        + "' for " + def.key());
            }
            if (constants.containsKey(field.name())) {
                prepared.put(field.name(), constants.get(field.name()).deepCopy());
            }
        }
        if (def.executionFactory() != null) {
            Map<String, JsonElement> validationFields = new LinkedHashMap<>();
            prepared.forEach((name, value) -> validationFields.put(name, value.deepCopy()));
            def.executionFactory().validatePreparedFields(Collections.unmodifiableMap(validationFields));
        }
        RecipeBuilder builder = host.builder(def.type(), def.prefix());
        return new SchemaRecipeBuilder(builder, def, host, Map.of(), prepared);
    }

    // ==================== ProxyObject ====================

    /// Caches resolved members and returns `null` for unknown names.
    @Override @CalledByDynamicCode
    @Doc("Returns a chainable executable: a forwarded delegate method, or a schema field setter.")
    @Param(name = "key", value = "delegate method name or schema field name")
    @Return("an executable returning this builder to keep the chain; null for unknown names")
    public Object getMember(String key) {
        ProxyExecutable cached = memberCache.get(key);
        if (cached != null) return cached;
        ProxyExecutable resolved = resolveMember(key);
        if (resolved != null) memberCache.put(key, resolved);
        return resolved;
    }

    /// Includes delegate and execution methods, schema functions and field setters.
    @Override @CalledByDynamicCode
    @Doc("Lists delegate method names plus schema field names.")
    @Return("array of all supported member names")
    public Object getMemberKeys() {
        return allKeys.toArray(String[]::new);
    }

    @Override
    @Doc("True only for delegate method names and schema field names.")
    public boolean hasMember(String key) {
        return allKeys.contains(key);
    }

    @Override
    @Doc("Throws: the recipe builder is read-only.")
    public void putMember(String key, Value value) {
        throw new UnsupportedOperationException("Recipe builder is read-only");
    }

    // Member resolution

    /// Resolves collisions in order: delegate, execution target, schema function, field setter.
    private ProxyExecutable resolveMember(String key) {
        List<Method> methods = delegateMethods.get(key);
        if (methods != null && !methods.isEmpty()) {
            return delegateExecutable(methods);
        }
        List<Method> targetMethods = executionMethods.get(key);
        if (targetMethods != null) return methodExecutable(targetMethods, executionTarget);
        Map<String, JsonElement> constants = def.functions().get(key);
        if (constants != null) {
            return args -> {
                if (args.length != 0) {
                    throw new IllegalArgumentException("[NEKO-5216] Recipe function " + key
                            + " expects no arguments for " + def.key());
                }
                constants.forEach((name, value) -> host.applyEncodedField(delegate, def.fields().get(name), value));
                return this;
            };
        }
        RecipeFieldDefinition field = def.fields().get(fieldFunctions.get(key));
        if (field != null) {
            return fieldExecutable(field);
        }
        return null;
    }

    /// Rebinds a fluent delegate result to this wrapper so schema setters remain available.
    private ProxyExecutable delegateExecutable(List<Method> methods) {
        return methodExecutable(methods, delegate);
    }

    private ProxyExecutable methodExecutable(List<Method> methods, Object target) {
        return args -> {
            for (Method m : methods) {
                int total = m.getParameterCount();
                int required = RecipeReflectionUtil.requiredParamCount(m);
                if (args.length >= required && args.length <= total) {
                    Object[] converted = RecipeReflectionUtil.convertArgs(m, args, total);
                    if (converted == null) continue;
                    Object result = RecipeReflectionUtil.invoke(m, target, converted);
                    return result == delegate || result == executionTarget && result != null ? this : result;
                }
            }
            throw new IllegalArgumentException("No overload of '" + methods.get(0).getName()
                    + "' accepts " + args.length + " argument(s) on " + def.key());
        };
    }

    /** Builds the single-argument setter that applies a schema field through the host and
     *  returns this wrapper for chaining. */
    private ProxyExecutable fieldExecutable(RecipeFieldDefinition field) {
        return args -> {
            if (args.length != 1) {
                throw new IllegalArgumentException("Schema field '" + field.name()
                        + "' setter expects exactly 1 argument, got " + args.length);
            }
            if (def.requiresPreparedFields()) {
                JsonElement encoded = host.convertField(field, args[0]);
                if (encoded == null) {
                    throw new IllegalArgumentException("[NEKO-5215] Recipe encoder returned null for "
                            + def.key() + "." + field.name());
                }
                host.applyEncodedField(delegate, field, encoded);
            } else {
                host.applyField(delegate, field, args[0]);
            }
            return this;
        };
    }
}
