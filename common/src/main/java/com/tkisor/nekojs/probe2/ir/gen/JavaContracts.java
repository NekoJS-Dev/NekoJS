package com.tkisor.nekojs.probe2.ir.gen;

import com.tkisor.nekojs.core.reflect.FunctionalInterfaceResolver;
import com.tkisor.nekojs.core.reflect.JavaGenericTypes;

import java.lang.reflect.GenericArrayType;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/// The generic-contract rules that make a declaration's signature differ from the signature the
/// implementing class actually carries.
///
/// Three cases drive all of it, and every one of them needs the class hierarchy rather than a
/// single method:
///
/// - an inherited method's signature must be expressed in the host's type variables;
/// - bytecode injection can erase an implementation's `Signature` attribute while the interface
///   keeps the typed contract, so the erased form has to be restored from an agreed contract;
/// - a covariant override makes `javac` emit a bridge with the same parameters, which is not a
///   legal overload anywhere.
///
/// Results are cached per generation run. The cache is an instance field rather than a static one
/// because a run happens once per lifecycle and keeping reflections alive past it only costs
/// memory.
///
/// Substitution is not done here: [TypeSubstitutions] keeps one consolidated table per host class,
/// so an inherited signature is expressed in the host's variables with a single pass instead of a
/// hierarchy walk per member.
final class JavaContracts {

    private record InterfaceMethodKey(String name, List<Type> parameters) {
    }

    private final Map<Class<?>, List<Method>> interfaceMethodCache = new HashMap<>();

    private final TypeSubstitutions table;

    JavaContracts(TypeSubstitutions table) {
        this.table = table;
    }

    /// Every method declared by an interface reachable from `cls`, breadth-first and deduplicated.
    List<Method> interfaceMethods(Class<?> cls) {
        return interfaceMethodCache.computeIfAbsent(cls, JavaContracts::computeInterfaceMethods);
    }

    private static List<Method> computeInterfaceMethods(Class<?> cls) {
        List<Method> methods = new ArrayList<>();
        collectInterfaceMethods(cls, new HashSet<>(), methods);
        return List.copyOf(methods);
    }

    private static void collectInterfaceMethods(Class<?> cls, Set<Class<?>> visited, List<Method> methods) {
        if (cls == null || !visited.add(cls)) {
            return;
        }
        if (cls.isInterface()) {
            Arrays.stream(cls.getMethods())
                .filter(method -> method.getDeclaringClass() == cls)
                .forEach(methods::add);
        }
        for (Class<?> parent : cls.getInterfaces()) {
            collectInterfaceMethods(parent, visited, methods);
        }
        collectInterfaceMethods(cls.getSuperclass(), visited, methods);
    }

    /// Resolves an inherited method in the host's type variables.
    ///
    /// @throws IllegalStateException when the hierarchy does not reach the declaring type
    FunctionalInterfaceResolver.Signature inheritedSignature(Class<?> cls, Method method) {
        FunctionalInterfaceResolver.Signature signature = table.resolve(cls, method);
        if (signature == null) {
            throw new IllegalStateException("[NEKO-4121] Inherited method signature is unreachable: "
                + cls.getName() + " -> " + method.toGenericString());
        }
        return signature;
    }

    /// Restores a whole signature from an interface contract when the implementation's generic
    /// information was erased.
    ///
    /// @param jsVisible tells whether a method is exposed; a contract that is not exposed cannot
    ///                  describe the declaration
    /// @return the agreed contract, or `null` when there is none or the interfaces disagree
    FunctionalInterfaceResolver.Signature interfaceMethodContract(Class<?> cls, Method method,
                                                                  Predicate<Method> jsVisible) {
        if (cls.isInterface() || Modifier.isStatic(method.getModifiers())
            || method.getTypeParameters().length != 0
            || !(method.getGenericReturnType() instanceof Class<?>)
            || !Arrays.equals(method.getGenericParameterTypes(), method.getParameterTypes())) {
            return null;
        }
        FunctionalInterfaceResolver.Signature agreed = null;
        for (Method candidate : interfaceMethods(cls)) {
            if (Modifier.isStatic(candidate.getModifiers()) || !Modifier.isPublic(candidate.getModifiers())
                || candidate.isBridge() || candidate.isSynthetic()
                || !candidate.getName().equals(method.getName())
                || !Arrays.equals(candidate.getParameterTypes(), method.getParameterTypes())
                || candidate.getReturnType() != method.getReturnType()) {
                continue;
            }
            FunctionalInterfaceResolver.Signature signature = table.resolve(cls, candidate);
            if (signature == null || signature.typeParameters().isEmpty() || !jsVisible.test(candidate)) {
                return null;
            }
            Set<TypeVariable<?>> variables = new HashSet<>(JavaGenericTypes.parameters(cls));
            variables.addAll(signature.typeParameters());
            if (!contractInScope(signature.returnType(), variables)
                || signature.parameterTypes().stream().anyMatch(type -> !contractInScope(type, variables))
                || signature.typeParameters().stream()
                .flatMap(variable -> Arrays.stream(variable.getBounds()))
                .anyMatch(type -> !contractInScope(type, variables))) {
                return null;
            }
            if (agreed != null && !sameMethodContract(agreed, signature)) {
                return null;
            }
            agreed = signature;
        }
        return agreed;
    }

    /// Restores only the return type from an interface contract.
    ///
    /// @return `original` when no single contract applies
    Type interfaceReturnContract(Class<?> cls, Method method, Type original) {
        if (cls.isInterface() || Modifier.isStatic(method.getModifiers())
            || method.getTypeParameters().length != 0
            || !(original instanceof Class<?> raw) || raw.getTypeParameters().length == 0) {
            return original;
        }
        Type agreed = null;
        for (Method candidate : interfaceMethods(cls)) {
            if (Modifier.isStatic(candidate.getModifiers()) || !Modifier.isPublic(candidate.getModifiers())
                || candidate.isBridge() || candidate.isSynthetic()
                || !candidate.getName().equals(method.getName())
                || !Arrays.equals(candidate.getParameterTypes(), method.getParameterTypes())
                || candidate.getReturnType() != raw) {
                continue;
            }
            FunctionalInterfaceResolver.Signature signature = table.resolve(cls, candidate);
            if (signature == null || !signature.typeParameters().isEmpty()
                || !(signature.returnType() instanceof ParameterizedType result)
                || result.getRawType() != raw || !contractInScope(result, cls)) {
                return original;
            }
            if (agreed != null && !sameContract(agreed, result)) {
                return original;
            }
            agreed = result;
        }
        return agreed == null ? original : agreed;
    }

    /// Keeps the real overloads while selecting the most specific inherited covariant result.
    ///
    /// Each candidate is resolved once: the selected entry carries the signature the comparison
    /// already produced, instead of asking for it again on every pairwise check.
    List<Method> covariantInterfaceMethods(Class<?> cls, List<Method> candidates) {
        Map<InterfaceMethodKey, List<Resolved>> groups = new LinkedHashMap<>();
        for (Method candidate : candidates) {
            Resolved current = new Resolved(candidate, inheritedSignature(cls, candidate));
            InterfaceMethodKey key = new InterfaceMethodKey(candidate.getName(), current.signature().parameterTypes());
            List<Resolved> group = groups.computeIfAbsent(key, ignored -> new ArrayList<>());
            Class<?> result = FunctionalInterfaceResolver.rawClass(current.signature().returnType());
            boolean covered = false;
            for (var iterator = group.iterator(); iterator.hasNext(); ) {
                Resolved previous = iterator.next();
                Type previousType = previous.signature().returnType();
                Class<?> previousResult = FunctionalInterfaceResolver.rawClass(previousType);
                if (previousType.equals(current.signature().returnType())
                    || result != null && previousResult != null && result != previousResult
                    && result.isAssignableFrom(previousResult)) {
                    covered = true;
                    break;
                }
                if (result != null && previousResult != null && previousResult != result
                    && previousResult.isAssignableFrom(result)) {
                    iterator.remove();
                }
            }
            if (!covered) {
                group.add(current);
            }
        }
        List<Method> selected = new ArrayList<>();
        groups.values().forEach(group -> group.forEach(entry -> selected.add(entry.method())));
        return selected;
    }

    /// One candidate paired with the resolution its comparison used.
    private record Resolved(Method method, FunctionalInterfaceResolver.Signature signature) {
    }

    /// Deterministic order for overload candidates: real declarations before synthetic bridges,
    /// then by name, parameter types and generic return type.
    static int compareCandidates(Method left, Method right) {
        boolean leftSynthetic = left.isSynthetic() || left.isBridge();
        boolean rightSynthetic = right.isSynthetic() || right.isBridge();
        if (leftSynthetic != rightSynthetic) {
            return leftSynthetic ? 1 : -1;
        }
        return candidateKey(left).compareTo(candidateKey(right));
    }

    private static String candidateKey(Method method) {
        StringBuilder key = new StringBuilder(method.getName());
        for (Type type : method.getGenericParameterTypes()) {
            key.append('|').append(type.getTypeName());
        }
        return key.append("->").append(method.getGenericReturnType().getTypeName()).toString();
    }

    private static boolean sameMethodContract(FunctionalInterfaceResolver.Signature left,
                                               FunctionalInterfaceResolver.Signature right) {
        if (left.typeParameters().size() != right.typeParameters().size()) {
            return false;
        }
        Map<TypeVariable<?>, Type> substitutions = new HashMap<>();
        for (int index = 0; index < left.typeParameters().size(); index++) {
            substitutions.put(right.typeParameters().get(index), left.typeParameters().get(index));
        }
        for (int index = 0; index < left.typeParameters().size(); index++) {
            Type[] bounds = Arrays.stream(right.typeParameters().get(index).getBounds())
                .map(type -> FunctionalInterfaceResolver.substitute(type, substitutions))
                .toArray(Type[]::new);
            if (!sameContracts(left.typeParameters().get(index).getBounds(), bounds)) {
                return false;
            }
        }
        return sameContract(left.returnType(),
                FunctionalInterfaceResolver.substitute(right.returnType(), substitutions))
            && sameContracts(left.parameterTypes().toArray(Type[]::new), right.parameterTypes().stream()
            .map(type -> FunctionalInterfaceResolver.substitute(type, substitutions))
            .toArray(Type[]::new));
    }

    private static boolean contractInScope(Type type, Class<?> cls) {
        return contractInScope(type, new HashSet<>(JavaGenericTypes.parameters(cls)));
    }

    private static boolean contractInScope(Type type, Set<TypeVariable<?>> variables) {
        if (type instanceof TypeVariable<?> variable) {
            return variables.contains(variable);
        }
        if (type instanceof ParameterizedType parameterized) {
            return (parameterized.getOwnerType() == null || contractInScope(parameterized.getOwnerType(), variables))
                && Arrays.stream(parameterized.getActualTypeArguments())
                .allMatch(argument -> contractInScope(argument, variables));
        }
        if (type instanceof GenericArrayType array) {
            return contractInScope(array.getGenericComponentType(), variables);
        }
        if (type instanceof WildcardType wildcard) {
            return Arrays.stream(wildcard.getUpperBounds()).allMatch(bound -> contractInScope(bound, variables))
                && Arrays.stream(wildcard.getLowerBounds()).allMatch(bound -> contractInScope(bound, variables));
        }
        return type instanceof Class<?>;
    }

    private static boolean sameContract(Type left, Type right) {
        if (left == null || right == null) {
            return left == right;
        }
        if (left instanceof ParameterizedType a && right instanceof ParameterizedType b) {
            return a.getRawType().equals(b.getRawType())
                && sameContract(a.getOwnerType(), b.getOwnerType())
                && sameContracts(a.getActualTypeArguments(), b.getActualTypeArguments());
        }
        if (left instanceof GenericArrayType a && right instanceof GenericArrayType b) {
            return sameContract(a.getGenericComponentType(), b.getGenericComponentType());
        }
        if (left instanceof WildcardType a && right instanceof WildcardType b) {
            return sameContracts(a.getUpperBounds(), b.getUpperBounds())
                && sameContracts(a.getLowerBounds(), b.getLowerBounds());
        }
        return left.equals(right);
    }

    private static boolean sameContracts(Type[] left, Type[] right) {
        if (left.length != right.length) {
            return false;
        }
        for (int index = 0; index < left.length; index++) {
            if (!sameContract(left[index], right[index])) {
                return false;
            }
        }
        return true;
    }
}
