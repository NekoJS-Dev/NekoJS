package com.tkisor.nekojs.probe2.ir.gen;

import com.tkisor.nekojs.core.reflect.FunctionalInterfaceResolver;
import com.tkisor.nekojs.core.reflect.JavaGenericTypes;
import com.tkisor.nekojs.probe2.ir.transform.TypeAdapter;
import com.tkisor.nekojs.probe2.ir.type.VariableType;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/// The consolidated substitution table behind [JavaContracts].
///
/// # One table per host, not one walk per member
/// [#scope(Class)] maps every type variable the ancestry mentions onto the type the host itself sees,
/// so `Ta -> Tb` and `Tb -> Te` collapse into a single `Ta -> Te`. One pass over a signature then
/// removes the whole chain, which is why [FunctionalInterfaceResolver#substitute] may keep its
/// "never expand a replacement" rule — the values are already closed. A per-member hierarchy walk
/// would re-derive the same edges for every inherited overload, and [JavaContracts] resolves one
/// candidate per comparison when de-duplicating covariant interface methods, so that shape is
/// quadratic exactly where a wide interface lives.
///
/// # Two views of one table
/// [#scope(Class)] keeps the table in reflection terms: keys are [TypeVariable]s, values are
/// reflection [Type]s. That is where it has to be computed, because the closure rewrites reflection
/// types and reusing [FunctionalInterfaceResolver#substitute] is what keeps this class from owning a
/// second implementation of wildcards, owner types and nested arguments.
///
/// [#projected(Class)] is the same table once a caller needs to look a variable up: a
/// [com.tkisor.nekojs.probe2.ir.type.VariableType] identifies its variable through the raw type, so a
/// node indexes an entry, and a value that is a host variable maps back to the very node
/// [com.tkisor.nekojs.probe2.ir.ClassDecl#typeParams] declares.
///
/// # Traversal
/// Only `getGenericSuperclass()` and `getGenericInterfaces()` are followed: an ancestor's arguments
/// are never reachable through anything else. The walk is acyclic — Java forbids cyclic
/// inheritance — and the cache answers a diamond's second path, so no visiting set is needed.
/// Direct interfaces are merged in name order, so a result never depends on the order a class file
/// happens to list its interfaces in.
final class TypeSubstitutions {

    private final TypeAdapter types;

    /// One map per host class; see the class note for why it is not built per member.
    private final Map<Class<?>, Map<TypeVariable<?>, Type>> scopeByClass = new HashMap<>();

    /// The same table in IR terms; a projection allocates container nodes, so it is built once.
    private final Map<Class<?>, Map<VariableType, com.tkisor.nekojs.probe2.ir.type.Type>> projectedByClass =
        new HashMap<>();

    /// Cheap after the first lookup, and [JavaContracts] asks for the same member more than once.
    private final Map<Class<?>, Map<Method, FunctionalInterfaceResolver.Signature>> signatureByClass =
        new HashMap<>();

    TypeSubstitutions(TypeAdapter types) {
        this.types = Objects.requireNonNull(types, "types == null");
    }

    /// The host's own variables plus every ancestor variable, all expressed in the host's scope.
    ///
    /// @param cls the host; `null` is the superclass of an interface or of `Object`
    /// @return an immutable map; empty for `Object`, a primitive, or a type nothing generic reaches
    Map<TypeVariable<?>, Type> scope(@Nullable Class<?> cls) {
        if (cls == null || cls == Object.class || cls.isPrimitive()) {
            return Map.of();
        }
        Map<TypeVariable<?>, Type> cached = scopeByClass.get(cls);
        if (cached == null) {
            // Not `computeIfAbsent`: building one table recursively asks for the tables of the ancestry.
            cached = computeScope(cls);
            scopeByClass.put(cls, cached);
        }
        return cached;
    }

    /// The same table with IR nodes on both sides, for a caller that holds IR types.
    ///
    /// Keys are the nodes the declarations use, so a node obtained from anywhere — or built by a
    /// caller around the same declared variable — indexes the entry. Values are ordinary IR types; a
    /// value that is a host variable is the node the host declares.
    ///
    /// @return an immutable map, cached per host because mapping a value allocates container nodes
    Map<VariableType, com.tkisor.nekojs.probe2.ir.type.Type> projected(@Nullable Class<?> cls) {
        Map<TypeVariable<?>, Type> scope = scope(cls);
        if (scope.isEmpty()) {
            return Map.of();
        }
        Map<VariableType, com.tkisor.nekojs.probe2.ir.type.Type> cached = projectedByClass.get(cls);
        if (cached == null) {
            Map<VariableType, com.tkisor.nekojs.probe2.ir.type.Type> built = new HashMap<>(scope.size());
            // Keys come from the canonical node, never from an override: the key has to be the node
            // the declarations use, and an override may hand back a look-alike of its own.
            scope.forEach((variable, type) ->
                built.put(types.computeVariableType(variable), types.fromJava(type)));
            cached = Map.copyOf(built);
            projectedByClass.put(cls, cached);
        }
        return cached;
    }

    /// Resolves `method` as `cls` sees it.
    ///
    /// @return `null` when the declaring type is not a supertype of `cls`, which is the only way the
    ///     hierarchy can fail to reach a member Java reports on it
    @Nullable
    FunctionalInterfaceResolver.Signature resolve(Class<?> cls, Method method) {
        if (!method.getDeclaringClass().isAssignableFrom(cls)) {
            return null;
        }
        return signatureByClass.computeIfAbsent(cls, ignored -> new HashMap<>())
            .computeIfAbsent(method, member ->
                FunctionalInterfaceResolver.resolveIn(scope(cls), cls, member, Map.of()));
    }

    private Map<TypeVariable<?>, Type> computeScope(Class<?> cls) {
        // Arguments written on this class's own clauses are already in its scope, so they are the
        // outermost transformer in the merge below.
        Map<TypeVariable<?>, Type> declared = new HashMap<>();
        extract(cls.getGenericSuperclass(), declared);
        for (Type edge : cls.getGenericInterfaces()) {
            extract(edge, declared);
        }

        Map<TypeVariable<?>, Type> inherited = scope(cls.getSuperclass());
        List<Class<?>> contracts = new ArrayList<>(List.of(cls.getInterfaces()));
        contracts.sort(Comparator.comparing(Class::getName));
        List<Map<TypeVariable<?>, Type>> contractScopes = new ArrayList<>(contracts.size());
        for (Class<?> contract : contracts) {
            contractScopes.add(scope(contract));
        }

        if (inherited.isEmpty() && contractScopes.stream().allMatch(Map::isEmpty)) {
            return Map.copyOf(declared);
        }

        // Re-express the ancestry's maps in this class's scope, then let its own clauses win: they are
        // the closest edge, so they are never the ones to rewrite.
        Map<TypeVariable<?>, Type> merged = new HashMap<>(transform(inherited, declared));
        for (Map<TypeVariable<?>, Type> contractScope : contractScopes) {
            merged.putAll(transform(contractScope, declared));
        }
        merged.putAll(declared);
        return Map.copyOf(merged);
    }

    /// Rewrites every value of `mapping` through `transformer`.
    ///
    /// Values are already resolved, so this is one pass and never a fixpoint: a substituted argument
    /// that happens to name a variable of the same raw type belongs to the enclosing declaration, not
    /// to the map, and re-expanding it would loop.
    private static Map<TypeVariable<?>, Type> transform(Map<TypeVariable<?>, Type> mapping,
                                                        Map<TypeVariable<?>, Type> transformer) {
        if (mapping.isEmpty()) {
            return Map.of();
        }
        if (transformer.isEmpty()) {
            return mapping;
        }
        Map<TypeVariable<?>, Type> transformed = new HashMap<>(mapping.size());
        mapping.forEach((variable, type) ->
            transformed.put(variable, FunctionalInterfaceResolver.substitute(type, transformer)));
        return transformed;
    }

    /// Records one `parent<arguments>` clause as variable-to-argument entries.
    ///
    /// Reflection reports owner arguments only when the owner is itself parameterized, so a raw owner
    /// (`Outer.Inner<String>` with a generic `Outer`) yields fewer arguments than parameters; the
    /// arguments always line up with the tail. Anything below that is a `Signature` attribute that
    /// cannot be interpreted, which erasure already describes, so nothing is recorded instead of
    /// failing the whole declaration over one clause.
    private static void extract(@Nullable Type edge, Map<TypeVariable<?>, Type> into) {
        if (!(edge instanceof ParameterizedType parameterized)
            || !(parameterized.getRawType() instanceof Class<?> raw)) {
            return;
        }
        List<TypeVariable<?>> parameters = JavaGenericTypes.parameters(raw);
        List<Type> arguments = JavaGenericTypes.arguments(parameterized);
        int offset = parameters.size() - arguments.size();
        if (offset < 0) {
            return;
        }
        for (int index = 0; index < arguments.size(); index++) {
            into.put(parameters.get(offset + index), arguments.get(index));
        }
    }
}
