package com.tkisor.nekojs.probe2.ir.transform;

import com.tkisor.nekojs.probe2.ir.type.JavaArrayType;
import com.tkisor.nekojs.probe2.ir.type.JavaClassType;
import com.tkisor.nekojs.probe2.ir.type.JavaParameterizedType;
import com.tkisor.nekojs.probe2.ir.type.JavaType;
import com.tkisor.nekojs.probe2.ir.type.JavaVariableType;
import com.tkisor.nekojs.probe2.ir.type.JavaWildCardType;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.GenericArrayType;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/// Maps a `java.lang.reflect.Type` into the IR type model.
///
/// The adapter is a pure function of its input: no declaration context, no annotations, no
/// position. That is what makes [TypeAdapterOverride] a two-method interface and what lets the
/// adapter be tested on its own. Position-dependent mapping — the output view of a returned value,
/// the null union of a `@ScriptNullable` method, the input shape of a `@ScriptInput` parameter —
/// belongs to the generation pass, which owns the member the type sits on.
///
/// The input must already be concrete. Resolving which contract a method really declares, and
/// substituting type variables with their actual arguments, happens before this point; the adapter
/// only translates the shape.
public final class TypeAdapter {

    // using array instead of list to save iterator allocation
    private final TypeAdapterOverride[] genericOverrides;
    private final Map<TypeAdapterOverride.TargetType, TypeAdapterOverride[]> typedOverrides;

    public TypeAdapter(List<TypeAdapterOverride> overrides) {
        Objects.requireNonNull(overrides, "overrides == null");
        List<TypeAdapterOverride> generic = new ArrayList<>();
        Map<TypeAdapterOverride.TargetType, List<TypeAdapterOverride>> typed =
            new EnumMap<>(TypeAdapterOverride.TargetType.class);
        for (TypeAdapterOverride override : overrides) {
            Objects.requireNonNull(override, "override == null");
            TypeAdapterOverride.TargetType target = override.target();
            if (target == null) {
                generic.add(override);
            } else {
                typed.computeIfAbsent(target, ignored -> new ArrayList<>()).add(override);
            }
        }

        this.genericOverrides = generic.toArray(TypeAdapterOverride[]::new);
        this.typedOverrides = new EnumMap<>(TypeAdapterOverride.TargetType.class);
        typed.forEach((target, list) -> typedOverrides.put(target, list.toArray(TypeAdapterOverride[]::new)));
    }

    /// @return one mapped type per input, in order
    public List<JavaType> fromJava(Type[] types) {
        Objects.requireNonNull(types, "types == null");
        if (types.length == 0) {
            return List.of();
        }
        List<JavaType> mapped = new ArrayList<>(types.length);
        for (Type type : types) {
            mapped.add(fromJava(type));
        }
        return List.copyOf(mapped);
    }

    /// Maps `type`, passing `null` through.
    ///
    /// Reflection hands out nullable positions — `ParameterizedType#getOwnerType`, for instance —
    /// and the IR models those as nullable fields rather than as absent mappings.
    public @Nullable JavaType fromJavaOrNull(@Nullable Type type) {
        return type == null ? null : fromJava(type);
    }

    /// @throws IllegalArgumentException if `type` is an unsupported reflection type, or if an
    /// override claims it and then returns `null`
    public JavaType fromJava(Type type) {
        Objects.requireNonNull(type, "type == null");
        TypeAdapterOverride.TargetType shape = shapeOf(type);
        JavaType overridden = findOverridden(type, shape);
        if (overridden != null) {
            return overridden;
        } else if (type instanceof Class<?> cls) {
            return cls.isArray() ? new JavaArrayType(cls) : new JavaClassType(cls);
        } else if (type instanceof GenericArrayType array) {
            return new JavaArrayType(fromJava(array.getGenericComponentType()));
        } else if (type instanceof WildcardType wildcard) {
            return new JavaWildCardType(
                fromJava(wildcard.getUpperBounds()),
                fromJava(wildcard.getLowerBounds()));
        } else if (type instanceof TypeVariable<?> variable) {
            return new JavaVariableType(variable.getName(), fromJava(variable.getBounds()));
        } else if (type instanceof ParameterizedType parameterized) {
            return new JavaParameterizedType(
                fromJava(parameterized.getRawType()),
                fromJava(parameterized.getActualTypeArguments()),
                fromJavaOrNull(parameterized.getOwnerType()));
        }
        throw new IllegalArgumentException("[NEKO-4111] Unsupported java.lang.reflect.Type implementation: "
            + type.getClass().getName() + " (" + type.getTypeName() + ")");
    }

    /// The shape `type` takes, or `null` when it is not one the adapter understands.
    public static @Nullable TypeAdapterOverride.TargetType shapeOf(Type type) {
        if (type instanceof Class<?> cls) {
            return cls.isArray() ? TypeAdapterOverride.TargetType.ARRAY : TypeAdapterOverride.TargetType.CLASS;
        }
        if (type instanceof GenericArrayType) {
            return TypeAdapterOverride.TargetType.ARRAY;
        }
        if (type instanceof WildcardType) {
            return TypeAdapterOverride.TargetType.WILDCARD;
        }
        if (type instanceof TypeVariable<?>) {
            return TypeAdapterOverride.TargetType.VARIABLE;
        }
        if (type instanceof ParameterizedType) {
            return TypeAdapterOverride.TargetType.PARAMETERIZED;
        }
        return null;
    }

    /// Overrides that name a shape are more specific than those that do not, so they are consulted
    /// first; within a group the registration order decides.
    private @Nullable JavaType findOverridden(Type type, @Nullable TypeAdapterOverride.TargetType shape) {
        if (shape != null) {
            var candidates = typedOverrides.get(shape);
            if (candidates != null) {
                JavaType mapped = firstMatch(candidates, type);
                if (mapped != null) {
                    return mapped;
                }
            }
        }
        return firstMatch(genericOverrides, type);
    }

    private static @Nullable JavaType firstMatch(TypeAdapterOverride[] overrides, Type type) {
        for (TypeAdapterOverride override : overrides) {
            if (override.test(type)) {
                JavaType mapped = override.map(type);
                if (mapped == null) {
                    throw new IllegalArgumentException("[NEKO-4110] Type override returned null for: "
                        + type.getTypeName() + " from " + override.getClass().getName());
                }
                return mapped;
            }
        }
        return null;
    }
}
