package com.tkisor.nekojs.core.reflect;

import com.tkisor.nekojs.api.catalog.RecipeHandlerMethodEntry;
import com.tkisor.nekojs.api.catalog.RecipeNamespaceCatalogEntry;
import com.tkisor.nekojs.wrapper.RecipeReflectionUtil;

import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/// Reflects recipe namespace Java handler classes into catalog entries for Probe declaration
/// generation and runtime `RecipeSchema.describe(...)` inspection.
public final class RecipeHandlerCatalogReflector {
    private RecipeHandlerCatalogReflector() {}

    /// Builds a [RecipeNamespaceCatalogEntry] populated with reflected handler method signatures.
    public static RecipeNamespaceCatalogEntry withHandlerMethods(
            String namespace, Class<?> handlerClass, List<String> recipeTypes,
            boolean fallbackSupported, List<String> examples) {
        return new RecipeNamespaceCatalogEntry(namespace, handlerClass, recipeTypes,
                fallbackSupported, examples, collectHandlerMethods(handlerClass));
    }

    /// Collects all script-callable handler methods declared on `handlerClass`.
    public static List<RecipeHandlerMethodEntry> collectHandlerMethods(Class<?> handlerClass) {
        if (handlerClass == null) return List.of();
        List<RecipeHandlerMethodEntry> entries = new ArrayList<>();
        for (var methods : RecipeReflectionUtil.reflectMethods(handlerClass).values()) {
            for (Method method : methods) {
                entries.add(new RecipeHandlerMethodEntry(method.getName(), extractParams(method),
                        RecipeReflectionUtil.requiredParamCount(method),
                        JavaGenericTypes.toErasedTypeRef(method.getGenericReturnType())));
            }
        }
        return List.copyOf(entries);
    }

    private static List<RecipeHandlerMethodEntry.HandlerParam> extractParams(Method method) {
        List<RecipeHandlerMethodEntry.HandlerParam> params = new ArrayList<>();
        var genericTypes = method.getGenericParameterTypes();
        var paramTypes = method.getParameterTypes();
        for (int i = 0; i < paramTypes.length; i++) {
            Class<?> raw = paramTypes[i];
            boolean optional = raw == Optional.class;
            Class<?> display = raw;
            Type generic = genericTypes[i];
            if (optional && generic instanceof ParameterizedType pt && pt.getRawType() == Optional.class) {
                if (pt.getActualTypeArguments()[0] instanceof Class<?> c) display = c;
                generic = pt.getActualTypeArguments()[0]; // unwrap Optional<X> -> X
            }
            params.add(new RecipeHandlerMethodEntry.HandlerParam(
                    paramName(method, i, display), typeName(display), qualifiedName(display),
                    genericSignature(generic), optional, JavaGenericTypes.toErasedTypeRef(generic)));
        }
        return params;
    }

    private static String paramName(Method method, int index, Class<?> type) {
        var params = method.getParameters();
        if (index < params.length && !params[index].getName().startsWith("arg")) {
            return params[index].getName();
        }
        return simpleTypeName(type);
    }

    private static String typeName(Class<?> cls) {
        String raw = simpleTypeName(cls);
        // Map common Java types to JS-friendly names
        return switch (raw) {
            case "String" -> "string";
            case "ItemStack" -> "ItemStack";
            case "Ingredient" -> "Ingredient";
            case "RecipeJsonValue" -> "json";
            case "int", "float", "double" -> "number";
            case "boolean" -> "boolean";
            default -> raw;
        };
    }

    /// FQN for the parameter's Java type so Probe emits version-correct `java:...` imports instead
    /// of hard-coded MC-version packages. Returns `null` for primitives, `String`, and wrapper
    /// numbers which map straight to TypeScript primitives.
    private static String qualifiedName(Class<?> cls) {
        if (cls == Optional.class) return null;
        if (cls.isPrimitive()) return null;
        if (cls == String.class) return null;
        if (Number.class.isAssignableFrom(cls) || cls == Boolean.class) return null;
        return cls.getName();
    }

    /// Generic-aware type signature preserving type arguments, e.g.
    /// `List<Ingredient>` -> `"java.util.List<net.minecraft.world.item.crafting.Ingredient>"`.
    /// Falls back to `"java.lang.Object"` for wildcards or type variables.
    private static String genericSignature(Type type) {
        if (type instanceof ParameterizedType pt) {
            String raw = pt.getRawType().getTypeName();
            Type[] args = pt.getActualTypeArguments();
            StringBuilder sb = new StringBuilder(raw).append('<');
            for (int i = 0; i < args.length; i++) {
                if (i > 0) sb.append(", ");
                sb.append(genericSignature(args[i]));
            }
            return sb.append('>').toString();
        }
        if (type instanceof Class<?> c) return c.getName();
        return "java.lang.Object";
    }

    private static String simpleTypeName(Class<?> cls) {
        if (cls == Optional.class) return "any";
        String name = cls.getSimpleName();
        if (name.equals("RecipeJsonValue")) return "json";
        return name;
    }
}
