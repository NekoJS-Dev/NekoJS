package com.tkisor.nekojs.core.compiler.ecma;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.tkisor.nekojs.api.compiler.NekoCompileException;
import com.tkisor.nekojs.core.compiler.ecma.LocalTypes.Use;
import com.tkisor.nekojs.core.compiler.source.SourceText;
import com.tkisor.nekojs.core.types.TypeRef;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.tkisor.nekojs.core.types.TypeRef.*;

/// Only the reachable part of an explicitly requested local data type is serialized.
/// Reserve an index before visiting children so recursive objects have finite descriptors.
final class SchemaCompiler {
    private final SourceText source;
    private final int request;
    private final LocalTypes types = new LocalTypes();
    private final Map<Use, Integer> indices = new HashMap<>();
    private final Map<String, Integer> primitives = new HashMap<>();
    private final JsonArray nodes = new JsonArray();
    private int characters = 1 << 20;
    // Match the runtime descriptor reader's budget for list entries and tag cases.
    private int remaining = 65_536;

    SchemaCompiler(SourceText source, int request) {
        this.source = source;
        this.request = request;
    }

    String descriptor(Scope scope, TypeRef type) {
        JsonObject descriptor = new JsonObject();
        descriptor.addProperty("version", 1);
        descriptor.addProperty("root", add(new Use(scope, type), 0));
        descriptor.add("nodes", nodes);
        return descriptor.toString();
    }

    private int add(Use input, int depth) {
        if (depth > 48 || !types.spend()) throw failure(input.type(), "Schema complexity limit exceeded");
        Use use = types.resolve(input);
        TypeRef t = use.type();
        String primitive = t instanceof Named n && LocalTypes.primitive(n.name()) && n.arguments().isEmpty() ? n.name() : null;
        Integer known = primitive != null ? primitives.get(primitive) : indices.get(use);
        if (known != null) return known;
        if (nodes.size() >= 2048) throw failure(t, "Schema complexity limit exceeded");
        reserve(1, t);
        int index = nodes.size();
        if (primitive != null) primitives.put(primitive, index);
        else indices.put(use, index);
        var node = new JsonObject();
        nodes.add(node);
        if (primitive != null) {
            node.addProperty("kind", primitive);
        } else if (t instanceof Array array) {
            node.addProperty("kind", "array");
            node.addProperty("item", add(use.child(array.element()), depth + 1));
        } else if (t instanceof Tuple tuple) {
            reserve(tuple.items().size(), t);
            node.addProperty("kind", "tuple");
            var items = new JsonArray();
            for (var item : tuple.items()) items.add(add(use.child(item), depth + 1));
            node.add("items", items);
            if (tuple.required() < tuple.items().size()) node.addProperty("required", tuple.required());
            if (tuple.rest() != null) {
                Use tail = types.resolve(use.child(tuple.rest()));
                if (!(tail.type() instanceof Array array)) throw failure(t, "A schema tuple rest type must be an array");
                node.addProperty("rest", add(tail.child(array.element()), depth + 1));
            }
        } else if (t instanceof Enumeration enumeration) {
            if (enumeration.values().isEmpty()) throw failure(t, "An empty enum has no valid data values");
            JsonArray values = new JsonArray();
            for (Object v : enumeration.values()) literal(values, v, t);
            node.addProperty("kind", "enum");
            node.add("values", values);
        } else if (t instanceof Literal single) {
            JsonArray values = new JsonArray();
            literal(values, single.value(), t);
            node.addProperty("kind", "enum");
            node.add("values", values);
        } else if (t instanceof Union) {
            union(node, use, depth);
        } else {
            var object = types.properties(use);
            if (object == null) {
                String detail = t instanceof Named n ? " '" + n.name() + "'" : "";
                throw failure(t, "Cannot generate a data schema for this type" + detail);
            }
            node.addProperty("kind", "object");
            if (object.index() != null) {
                if (!object.fields().isEmpty()) throw failure(t, "A schema index signature cannot overlap fixed fields");
                node.addProperty("index", add(object.index(), depth + 1));
            }
            reserve(object.fields().size(), t);
            var list = new JsonArray();
            for (var field : object.fields()) {
                var item = new JsonObject();
                item.addProperty("name", checked(field.declaration().name(), t));
                item.addProperty("type", add(field.type(), depth + 1));
                if (field.declaration().optional()) item.addProperty("optional", true);
                list.add(item);
            }
            node.add("fields", list);
        }
        return index;
    }

    private void union(JsonObject node, Use use, int depth) {
        List<Use> leaves = new ArrayList<>();
        flatten(use, leaves, depth);
        leaves = new ArrayList<>(new java.util.LinkedHashSet<>(leaves));
        if (leaves.stream().allMatch(u -> u.type() instanceof Literal || u.type() instanceof Enumeration)) {
            JsonArray values = new JsonArray();
            for (Use leaf : leaves) {
                if (leaf.type() instanceof Literal l) literal(values, l.value(), l);
                if (leaf.type() instanceof Enumeration e) for (Object v : e.values()) literal(values, v, e);
            }
            node.addProperty("kind", "enum");
            node.add("values", values);
            return;
        }
        boolean nullable = leaves.removeIf(u -> u.type() instanceof Literal l && l.value() == null);
        if (nullable && leaves.size() == 1) {
            node.addProperty("kind", "nullable");
            node.addProperty("item", add(leaves.getFirst(), depth + 1));
            return;
        }
        var field = discriminator(leaves);
        if (field == null) {
            node.addProperty("kind", "union");
            reserve(leaves.size(), use.type());
        } else {
            node.addProperty("kind", "variant");
            reserve(leaves.size() + field.cases(), use.type());
            node.addProperty("field", checked(field.name(), use.type()));
        }
        if (nullable) node.addProperty("nullable", true);
        var branches = new JsonArray();
        for (Use leaf : leaves) branches.add(add(leaf, depth + 1));
        node.add("branches", branches);
    }

    private void flatten(Use use, List<Use> leaves, int depth) {
        if (depth > 48 || leaves.size() >= 512 || !types.spend()) {
            throw failure(use.type(), "Schema union limit exceeded");
        }
        if (use.type() instanceof Union union) {
            for (TypeRef choice : union.choices()) flatten(types.resolve(use.child(choice)), leaves, depth + 1);
        } else leaves.add(use);
    }

    private record Discriminator(String name, int cases) {}

    /// Select the first required, unambiguous literal field in declaration order.
    /// Resolved fields can refer back to the union, so never expand their object graphs.
    private Discriminator discriminator(List<Use> branches) {
        Map<String, Set<Object>> candidates = new LinkedHashMap<>();
        for (int i = 0; i < branches.size(); i++) {
            var fields = types.fields(branches.get(i));
            if (fields == null) return null;
            Set<String> valid = new HashSet<>();
            for (var field : fields) {
                String name = field.declaration().name();
                if (field.declaration().optional() || i > 0 && !candidates.containsKey(name)) continue;
                Use type = types.resolve(field.type());
                if (!(type.type() instanceof Literal || type.type() instanceof Union || type.type() instanceof Enumeration)) continue;
                Set<Object> tags = new HashSet<>();
                if (!tags(type, tags, 0)) continue;
                Set<Object> previous = candidates.computeIfAbsent(name, k -> new HashSet<>());
                if (tags.stream().noneMatch(previous::contains)) {
                    previous.addAll(tags);
                    valid.add(name);
                }
            }
            candidates.keySet().retainAll(valid);
            if (candidates.isEmpty()) return null;
        }
        var selected = candidates.entrySet().iterator().next();
        return new Discriminator(selected.getKey(), selected.getValue().size());
    }

    private boolean tags(Use use, Set<Object> values, int depth) {
        if (depth > 32 || !types.spend() || values.size() >= 512) return false;
        switch (use.type()) {
            case Literal literal -> values.add(normalize(literal.value()));
            case Enumeration enumeration -> {
                if (enumeration.values().size() > 512) return false;
                for (Object value : enumeration.values()) values.add(normalize(value));
            }
            case Union union -> {
                for (TypeRef choice : union.choices()) {
                    if (!tags(types.resolve(use.child(choice)), values, depth + 1)) return false;
                }
            }
            default -> { return false; }
        }
        return true;
    }

    private static Object normalize(Object literal) {
        // JavaScript Map treats both signs of zero as the same key.
        return literal instanceof Double number && number == 0 ? 0.0 : literal;
    }

    private void reserve(int count, TypeRef at) {
        if ((remaining -= count) < 0) throw failure(at, "Schema complexity limit exceeded");
    }

    private String checked(String value, TypeRef at) {
        if ((characters -= value.length()) < 0) throw failure(at, "Schema text limit exceeded");
        return value;
    }

    private void literal(JsonArray values, Object v, TypeRef at) {
        reserve(1, at);
        if (values.size() >= 512) throw failure(at, "Schema literal limit exceeded");
        if (v == null) values.add(com.google.gson.JsonNull.INSTANCE);
        else if (v instanceof String s) values.add(new JsonPrimitive(checked(s, at)));
        else if (v instanceof Boolean b) values.add(b);
        else if (v instanceof Double n && Double.isFinite(n)) values.add(n);
        else throw failure(at, "Expected a finite JSON literal");
    }

    private NekoCompileException failure(TypeRef type, String message) {
        var p = source.at(request);
        return source.error(type.at(), "NEKO-1035", message + " (Schema.of requested at "
                + (p.line() + 1) + ":" + (p.column() + 1) + ")");
    }
}
