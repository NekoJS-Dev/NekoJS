package com.tkisor.nekojs.core.compiler.ecma;

import com.tkisor.nekojs.core.types.TypeRef;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.tkisor.nekojs.core.types.TypeRef.*;

/// A type is resolved in its lexical declaration, with arguments interpreted at the use site.
/// Type queries have a separate, bounded lifetime from parsing and code generation.
final class LocalTypes {
    record Use(Scope scope, TypeRef type, Map<String, Use> parameters) {
        private static final Map<String, Use> EMPTY = Map.of();
        Use(Scope scope, TypeRef type) { this(scope, type, EMPTY); }
        Use child(TypeRef type) { return new Use(scope, type, parameters); }

        // Both syntax and parameter environments are shared. Walking the entire argument graph
        // on every cache lookup would be exponential for a type such as Pair<T, T>.
        @Override public boolean equals(Object other) {
            return other instanceof Use u && u.scope == scope && u.type == type && u.parameters == parameters;
        }

        @Override public int hashCode() {
            return 31 * (31 * System.identityHashCode(scope) + System.identityHashCode(type))
                    + System.identityHashCode(parameters);
        }
    }
    record Property(Field declaration, Use type) {}

    private int remaining = 32_768;
    private final Map<Map<String, Use>, Map<String, Use>> environments = new HashMap<>();
    private final Map<TypeRef, Array> arrays = new IdentityHashMap<>();

    boolean spend() { return --remaining >= 0; }

    Use resolve(Use use) {
        for (int depth = 0; depth < 32 && spend(); depth++) {
            if (!(use.type instanceof Named name)) return use;
            Use parameter = use.parameters.get(name.name());
            if (parameter != null) {
                if (!name.arguments().isEmpty()) break;
                use = parameter;
                continue;
            }
            Scope.TypeBinding binding = use.scope.type(name.name());
            if (binding == null) {
                if (name.arguments().size() == 1 && (name.name().equals("Array") || name.name().equals("ReadonlyArray"))) {
                    return use.child(arrays.computeIfAbsent(name, key -> new Array(name.at(), name.arguments().getFirst())));
                }
                return use;
            }
            if (binding.parameters().size() < name.arguments().size()) break;
            Map<String, Use> args = new HashMap<>();
            for (int i = 0; i < name.arguments().size(); i++) {
                TypeRef arg = name.arguments().get(i);
                args.put(binding.parameters().get(i), argument(use, arg));
            }
            for (int i = name.arguments().size(); i < binding.parameters().size(); i++) {
                String parameterName = binding.parameters().get(i);
                TypeRef fallback = binding.defaults().get(parameterName);
                if (fallback == null || !spend()) return use.child(new Opaque(name.at()));
                args.put(parameterName, argument(new Use(binding.owner(), fallback, args), fallback));
            }
            use = new Use(binding.owner(), binding.type(), intern(args));
        }
        return use.child(new Opaque(use.type.at()));
    }

    private Map<String, Use> intern(Map<String, Use> bindings) {
        return bindings.isEmpty() ? Use.EMPTY : environments.computeIfAbsent(Map.copyOf(bindings), k -> k);
    }

    /// Only capture parameters actually referenced by an argument. For instance, the
    /// recursive edge in Chain<T,U> -> Chain<[U,number],U> must not keep the old T alive.
    /// Visit syntax only, never the substituted types or other declarations.
    private Use argument(Use outer, TypeRef argument) {
        if (outer.parameters.isEmpty()) return outer.child(argument);
        if (argument instanceof Named n && n.arguments().isEmpty()) {
            Use parameter = outer.parameters.get(n.name());
            return parameter != null ? parameter : new Use(outer.scope, argument);
        }
        Map<String, Use> captures = new HashMap<>();
        var pending = new ArrayDeque<TypeRef>();
        pending.push(argument);
        while (!pending.isEmpty()) {
            if (!spend()) return new Use(outer.scope, new Opaque(argument.at()));
            switch (pending.pop()) {
                case Named n -> {
                    Use parameter = outer.parameters.get(n.name());
                    if (parameter != null) captures.put(n.name(), parameter);
                    pending.addAll(n.arguments());
                }
                case Array array -> pending.push(array.element());
                case Tuple tuple -> pending.addAll(tuple.items());
                case Shape shape -> shape.fields().forEach(field -> pending.push(field.type()));
                case Union union -> pending.addAll(union.choices());
                case Intersection intersection -> pending.addAll(intersection.parts());
                case Literal ignored -> {}
                case Enumeration ignored -> {}
                case Callable ignored -> {}
                case Opaque ignored -> {}
            }
        }
        return new Use(outer.scope, argument, intern(captures));
    }

    List<Property> fields(Use use) {
        Map<String, Property> result = new LinkedHashMap<>();
        return fields(use, result, 0) ? List.copyOf(result.values()) : null;
    }

    private boolean fields(Use use, Map<String, Property> result, int depth) {
        if (depth > 32 || !spend()) return false;
        if (use.type instanceof Shape shape) {
            for (Field field : shape.fields()) {
                if (!spend()) return false;
                var property = new Property(field, use.child(field.type()));
                var prior = result.putIfAbsent(field.name(), property);
                if (prior == null) continue;
                Property merged = intersect(prior, property);
                if (merged == null) return false;
                result.put(field.name(), merged);
            }
            return true;
        }
        if (!(use.type instanceof Intersection intersection)) return false;
        for (TypeRef part : intersection.parts()) {
            if (!fields(resolve(use.child(part)), result, depth + 1)) return false;
        }
        return true;
    }

    /// A repeated inherited field can be identical or narrow a primitive to a literal.
    /// Refuse incompatible intersections rather than silently discarding a constraint.
    private Property intersect(Property left, Property right) {
        Use a = resolve(left.type()), b = resolve(right.type());
        Property selected;
        if (a.equals(b) || a.type() instanceof Named x && b.type() instanceof Named y
                && x.arguments().isEmpty() && y.arguments().isEmpty() && primitive(x.name()) && x.name().equals(y.name())
                || a.type() instanceof Literal x && b.type() instanceof Literal y && sameLiteral(x.value(), y.value())) {
            selected = left;
        } else if (narrows(a.type(), b.type())) selected = right;
        else if (narrows(b.type(), a.type())) selected = left;
        else return null;
        Field field = selected.declaration();
        if (!field.optional() || left.declaration().optional() && right.declaration().optional()) return selected;
        return new Property(new Field(field.at(), field.name(), field.type(), false, field.readonly()), selected.type());
    }

    private static boolean narrows(TypeRef original, TypeRef next) {
        return original instanceof Named base && base.arguments().isEmpty() && primitive(base.name())
                && next instanceof Literal value && base.name().equals(kind(value.value()));
    }

    static boolean sameLiteral(Object a, Object b) {
        return a instanceof Double x && b instanceof Double y ? x.doubleValue() == y.doubleValue()
                : java.util.Objects.equals(a, b);
    }

    static boolean primitive(String name) {
        return name.equals("number") || name.equals("boolean") || name.equals("string");
    }

    static String kind(Object value) {
        if (value == null) return "null";
        if (value instanceof Boolean) return "boolean";
        if (value instanceof String) return "string";
        if (value instanceof Number) return "number";
        return "unknown";
    }
}
