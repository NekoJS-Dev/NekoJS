package com.tkisor.nekojs.core.compiler.ecma;

import com.tkisor.nekojs.core.types.TypeRef;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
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
    private final Map<Use, TypeRef> templates = new HashMap<>();
    private int templateDepth;
    private int templateCharacters = 1 << 20;
    private final Map<Map<String, Use>, Map<String, Use>> environments = new HashMap<>();
    private final Map<TypeRef, Array> arrays = new IdentityHashMap<>();

    boolean spend() { return --remaining >= 0; }

    Use resolve(Use use) {
        for (int depth = 0; depth < 32 && spend(); depth++) {
            if (use.type instanceof Template template) return use.child(template(use, template));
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

    /// Expand only a finite Cartesian product. Cache a sentinel first so a reference
    /// back to its own template cannot recurse during type or schema queries.
    private TypeRef template(Use use, Template template) {
        var unknown = new Opaque(template.at());
        TypeRef cached = templates.putIfAbsent(use, unknown);
        if (cached != null) return cached;
        if (templateDepth >= 24) return unknown;
        templateDepth++;
        try {
            Set<String> prefixes = Set.of("");
            for (TypeRef part : template.parts()) {
                Set<String> choices = new LinkedHashSet<>();
                if (!strings(resolve(use.child(part)), choices, 0)) return unknown;
                var next = new LinkedHashSet<String>();
                for (String prefix : prefixes) {
                    for (String choice : choices) {
                        if (!spend() || (templateCharacters -= prefix.length() + choice.length()) < 0) return unknown;
                        next.add(prefix + choice);
                        if (next.size() > 512) return unknown;
                    }
                }
                prefixes = next;
            }
            var result = new Enumeration(template.at(), "template literal", List.copyOf(prefixes));
            templates.put(use, result);
            return result;
        } finally {
            templateDepth--;
        }
    }

    private boolean strings(Use use, Set<String> values, int depth) {
        if (depth > 32 || !spend()) return false;
        switch (use.type) {
            case Literal literal -> values.add(text(literal.value()));
            case Enumeration enumeration -> {
                for (Object item : enumeration.values()) {
                    if (!spend()) return false;
                    values.add(text(item));
                }
            }
            case Union union -> {
                for (TypeRef choice : union.choices()) {
                    if (!strings(resolve(use.child(choice)), values, depth + 1)) return false;
                }
            }
            case Named n when n.name().equals("boolean") && n.arguments().isEmpty() -> {
                values.add("true");
                values.add("false");
            }
            default -> { return false; }
        }
        return values.size() <= 512;
    }

    private static String text(Object value) {
        return value instanceof Double n ? Literals.propertyNumber(n) : String.valueOf(value);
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
                case Tuple tuple -> {
                    pending.addAll(tuple.items());
                    if (tuple.rest() != null) pending.push(tuple.rest());
                }
                case Shape shape -> shape.fields().forEach(field -> pending.push(field.type()));
                case Union union -> pending.addAll(union.choices());
                case Intersection intersection -> pending.addAll(intersection.parts());
                case Literal ignored -> {}
                case Enumeration ignored -> {}
                case Template template -> pending.addAll(template.parts());
                case Callable ignored -> {}
                case Opaque ignored -> {}
            }
        }
        return new Use(outer.scope, argument, intern(captures));
    }

    record Properties(List<Property> fields, Use index) {}

    Properties properties(Use use) {
        var members = new Members();
        return collect(use, members, 0) ? new Properties(List.copyOf(members.fields.values()), members.index) : null;
    }

    List<Property> fields(Use use) {
        var result = properties(use);
        return result == null ? null : result.fields();
    }

    /// Preserve each field's lexical environment while projecting finite utility types.
    /// A string index, if present, also constrains every explicitly declared property.
    private final class Members {
        final Map<String, Property> fields = new LinkedHashMap<>();
        Use index;

        boolean put(Property property) {
            if (!spend()) return false;
            String name = property.declaration().name();
            var prior = fields.putIfAbsent(name, property);
            if (prior == null) return true;
            Property merged = intersect(prior, property);
            if (merged == null) return false;
            fields.put(name, merged);
            return true;
        }

        boolean index(Use value) {
            if (index != null && !index.equals(value)) return false;
            index = value;
            return true;
        }
    }

    private boolean collect(Use use, Members result, int depth) {
        if (depth > 32 || !spend()) return false;
        if (use.type instanceof Shape shape) {
            if (!shape.calls().isEmpty() || !shape.constructors().isEmpty()) return false;
            for (Field field : shape.fields()) {
                if (!result.put(new Property(field, use.child(field.type())))) return false;
            }
            return true;
        }
        if (use.type instanceof Intersection intersection) {
            for (TypeRef part : intersection.parts()) {
                if (!collect(resolve(use.child(part)), result, depth + 1)) return false;
            }
            return true;
        }
        if (!(use.type instanceof Named named)) return false;
        var args = named.arguments();
        String name = named.name();
        if ((name.equals("Record") || name.equals("#index")) && args.size() == 2) {
            Use key = resolve(use.child(args.getFirst()));
            Use value = use.child(args.getLast());
            if (key.type() instanceof Named n && n.name().equals("string") && n.arguments().isEmpty()) {
                return result.index(value);
            }
            Set<String> keys = new LinkedHashSet<>();
            if (!keys(key, keys, depth + 1)) return false;
            for (String k : keys) {
                if (!result.put(new Property(new Field(named.at(), k, value.type(), false, false), value))) return false;
            }
            return true;
        }
        if (name.startsWith("#")) name = name.substring(1);
        boolean project = name.equals("Pick") || name.equals("Omit");
        if (project ? args.size() != 2 : args.size() != 1 ||
                !(name.equals("Partial") || name.equals("Required") || name.equals("Readonly"))) return false;
        var source = new Members();
        if (!collect(resolve(use.child(args.getFirst())), source, depth + 1)) return false;
        Set<String> selected = new LinkedHashSet<>();
        if (project) {
            if (source.index != null || !keys(resolve(use.child(args.getLast())), selected, depth + 1)) return false;
            if (name.equals("Pick") && !source.fields.keySet().containsAll(selected)) return false;
        }
        if (source.index != null && !result.index(source.index)) return false;
        for (Property property : source.fields.values()) {
            Field field = property.declaration();
            if (project && name.equals("Pick") != selected.contains(field.name())) continue;
            boolean optional = switch (name) {
                case "Partial" -> true;
                case "Required" -> false;
                default -> field.optional();
            };
            var target = new Field(field.at(), field.name(), field.type(), optional,
                    field.readonly() || name.equals("Readonly"), field.isStatic());
            if (!result.put(new Property(target, property.type()))) return false;
        }
        return true;
    }

    private boolean keys(Use input, Set<String> keys, int depth) {
        if (depth > 32 || !spend()) return false;
        if (input.type instanceof Union union) {
            for (TypeRef item : union.choices()) {
                if (!keys(resolve(input.child(item)), keys, depth + 1)) return false;
            }
            return true;
        }
        if (input.type instanceof Enumeration enumeration) {
            for (Object value : enumeration.values()) {
                if (!spend() || !key(value, keys)) return false;
            }
            return true;
        }
        return input.type instanceof Literal literal && key(literal.value(), keys);
    }

    private static boolean key(Object value, Set<String> keys) {
        if (value instanceof String text) keys.add(text);
        else if (value instanceof Double number && Double.isFinite(number)) keys.add(Literals.propertyNumber(number));
        else return false;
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
