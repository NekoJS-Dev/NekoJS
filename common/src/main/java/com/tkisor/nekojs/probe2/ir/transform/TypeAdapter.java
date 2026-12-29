package com.tkisor.nekojs.probe2.ir.transform;

import com.tkisor.nekojs.probe2.ir.type.ArrayType;
import com.tkisor.nekojs.probe2.ir.type.ClassType;
import com.tkisor.nekojs.probe2.ir.type.ParamType;
import com.tkisor.nekojs.probe2.ir.type.Type;
import com.tkisor.nekojs.probe2.ir.type.VariableType;
import com.tkisor.nekojs.probe2.ir.type.WildType;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.GenericArrayType;
import java.lang.reflect.TypeVariable;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/// Maps a `java.lang.reflect.Type` into the IR type model.
///
/// The adapter maps a reflection shape and nothing else: no declaration context, no annotations, no
/// position. That is what makes [TypeAdapterOverride] a two-method interface and what lets the
/// adapter be tested on its own. Position-dependent mapping — the output view of a returned value,
/// the null union of a `@ScriptNullable` method, the input shape of a `@ScriptInput` parameter —
/// belongs to the generation pass, which owns the member the type sits on.
///
/// The input must already be concrete. Resolving which contract a method really declares, and
/// substituting type variables with their actual arguments, happens before this point; the adapter
/// only translates the shape.
///
/// # The one piece of state
/// A type variable's bound may name the variable itself (`T extends Comparable<T>`, `E extends
/// Enum<E>`), so resolving bounds eagerly and recursively cannot terminate. The adapter therefore
/// keeps one node per reflected [TypeVariable] and publishes it *before* resolving its bounds, which
/// turns the self-reference into a cycle instead of an expansion — the same arrangement Rhino's
/// `AbstractCacheFactory#create(TypeVariable)` uses. Two adapters map the same input to structurally
/// equal but distinct nodes; one adapter maps it to the same node.
///
/// The cache is per adapter, and an adapter belongs to one run: it is not thread-safe and is not
/// meant to outlive the generation that created it. `bounds` is written after the node is published,
/// so a cache that allowed other threads in would not make that write visible anyway.
public final class TypeAdapter {

    // using array instead of list to save iterator allocation
    private final TypeAdapterOverride[] genericOverrides;
    private final Map<TypeAdapterOverride.TargetType, TypeAdapterOverride[]> typedOverrides;

    /// One node per reflected type variable; see the class note for why this is not an optimisation.
    private final Map<TypeVariable<?>, VariableType> variableCache = new HashMap<>();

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
    public List<Type> fromJava(java.lang.reflect.Type[] types) {
        Objects.requireNonNull(types, "types == null");
        if (types.length == 0) {
            return List.of();
        }
        List<Type> mapped = new ArrayList<>(types.length);
        for (java.lang.reflect.Type type : types) {
            mapped.add(fromJava(type));
        }
        return List.copyOf(mapped);
    }

    /// Maps `type`, passing `null` through.
    ///
    /// Reflection hands out nullable positions — `ParameterizedType#getOwnerType`, for instance —
    /// and the IR models those as nullable fields rather than as absent mappings.
    public @Nullable Type fromJavaOrNull(@Nullable java.lang.reflect.Type type) {
        return type == null ? null : fromJava(type);
    }

    /// @throws IllegalArgumentException if `type` is an unsupported reflection type, or if an
    /// override claims it and then returns `null`
    public Type fromJava(java.lang.reflect.Type type) {
        Objects.requireNonNull(type, "type == null");
        TypeAdapterOverride.TargetType shape = shapeOf(type);
        Type overridden = findOverridden(type, shape);
        if (overridden != null) {
            return overridden;
        } else if (type instanceof Class<?> cls) {
            return cls.isArray() ? new ArrayType(cls) : new ClassType(cls);
        } else if (type instanceof GenericArrayType array) {
            return new ArrayType(fromJava(array.getGenericComponentType()));
        } else if (type instanceof java.lang.reflect.WildcardType wildcard) {
            return new WildType(
                fromJava(wildcard.getUpperBounds()),
                fromJava(wildcard.getLowerBounds()));
        } else if (type instanceof TypeVariable<?> variable) {
            return computeVariableType(variable);
        } else if (type instanceof java.lang.reflect.ParameterizedType parameterized) {
            return new ParamType(
                fromJava(parameterized.getRawType()),
                fromJava(parameterized.getActualTypeArguments()),
                fromJavaOrNull(parameterized.getOwnerType()));
        }
        throw new IllegalArgumentException("[NEKO-4111] Unsupported java.lang.reflect.Type implementation: "
            + type.getClass().getName() + " (" + type.getTypeName() + ")");
    }

    /// A more narrow variant of [#fromJava(java.lang.reflect.Type)], that only accepts and produces
    /// types representing type variable.
    ///
    /// [TypeAdapterOverride] handling of this method is slightly different. In addition to matching
    /// [TypeAdapterOverride#target], the overridden type should also be a [VariableType], otherwise
    /// it will be ignored.
    public VariableType fromJavaVariable(TypeVariable<?> variable) {
        var candidates = typedOverrides.get(TypeAdapterOverride.TargetType.VARIABLE);
        if (candidates != null && firstMatch(candidates, variable) instanceof VariableType variableType) {
            return variableType;
        }

        if (firstMatch(genericOverrides, variable) instanceof VariableType variableType) {
            return variableType;
        }

        return computeVariableType(variable);
    }

    /// The canonical node for `variable`, ignoring every [TypeAdapterOverride].
    ///
    /// Declarations are built from this node, so a table or a caller that needs to recognise a
    /// declared variable has to ask for the same one: an override may map a variable to a node of its
    /// own, and comparing against that node would not find the declaration's.
    @ApiStatus.Internal
    public VariableType computeVariableType(TypeVariable<?> variable) {
        VariableType cached = variableCache.get(variable);
        if (cached != null) {
            return cached;
        }

        VariableType created = new VariableType(variable);
        variableCache.put(variable, created);
        try {
            // resolve bounds later to handle self reference: "T extends Comparable<T>"
            created.bounds = fromJava(variable.getBounds());
        } catch (RuntimeException | Error failure) {
            variableCache.remove(variable, created);
            throw failure;
        }
        return created;
    }

    /// The shape `type` takes, or `null` when it is not one the adapter understands.
    public static @Nullable TypeAdapterOverride.TargetType shapeOf(java.lang.reflect.Type type) {
        if (type instanceof Class<?> cls) {
            return cls.isArray() ? TypeAdapterOverride.TargetType.ARRAY : TypeAdapterOverride.TargetType.CLASS;
        }
        if (type instanceof GenericArrayType) {
            return TypeAdapterOverride.TargetType.ARRAY;
        }
        if (type instanceof java.lang.reflect.WildcardType) {
            return TypeAdapterOverride.TargetType.WILDCARD;
        }
        if (type instanceof TypeVariable<?>) {
            return TypeAdapterOverride.TargetType.VARIABLE;
        }
        if (type instanceof java.lang.reflect.ParameterizedType) {
            return TypeAdapterOverride.TargetType.PARAMETERIZED;
        }
        return null;
    }

    /// Overrides that name a shape are more specific than those that do not, so they are consulted
    /// first; within a group the registration order decides.
    private @Nullable Type findOverridden(java.lang.reflect.Type type,
                                          @Nullable TypeAdapterOverride.TargetType shape) {
        if (shape != null) {
            var candidates = typedOverrides.get(shape);
            if (candidates != null) {
                Type mapped = firstMatch(candidates, type);
                if (mapped != null) {
                    return mapped;
                }
            }
        }
        return firstMatch(genericOverrides, type);
    }

    private static @Nullable Type firstMatch(TypeAdapterOverride[] overrides, java.lang.reflect.Type type) {
        for (TypeAdapterOverride override : overrides) {
            if (override.test(type)) {
                Type mapped = override.map(type);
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
