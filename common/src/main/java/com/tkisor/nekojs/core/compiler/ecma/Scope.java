package com.tkisor.nekojs.core.compiler.ecma;

import com.tkisor.nekojs.core.types.TypeRef;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/// Value and type bindings are distinct. Only exported members survive a reopened namespace.
final class Scope {
    record TypeBinding(Scope owner, List<String> parameters, TypeRef type, Map<String, TypeRef> defaults,
                       boolean mergeable) {
        TypeBinding(Scope owner, List<String> parameters, TypeRef type) {
            this(owner, parameters, type, Map.of(), false);
        }
    }
    record Signature(int at, Scope owner, List<String> generics, List<TypeRef.Parameter> parameters) {}

    static final class Symbol {
        boolean schema;
        List<Signature> overloads;
        boolean declared;
        boolean exported;
        boolean qualified;
        int availableFrom;
        Signature signature;
        Syntax.Fields members;
        boolean mutated;
        EnumConstants enumeration;
        TypeRef annotation;
        Scope annotationScope;
        int patternStart;
        int patternEnd;

        void annotate(Scope scope, TypeRef type) {
            annotationScope = scope;
            annotation = type;
        }

        void overload(Signature candidate) {
            if (overloads == null) overloads = new ArrayList<>();
            overloads.add(candidate);
        }
        Scope owner;
    }

    static final class Namespace {
        final Set<String> exports = new HashSet<>();
        final Map<String, Namespace> nested = new HashMap<>();
        final Map<String, EnumConstants> enums = new HashMap<>();
        final Map<String, TypeBinding> types = new HashMap<>();
    }

    final Scope parent;
    final Map<String, Symbol> values = new HashMap<>();
    final Map<String, TypeBinding> types = new HashMap<>();
    final Map<String, Namespace> namespaces = new HashMap<>();
    final boolean function;
    boolean body;
    boolean async;
    int listDepth = -1;
    int listStart;
    int listMark;
    ResourceManagement.Block resources;
    boolean runtime;
    String container;
    String parameter;
    boolean shadowed;
    int superCalls;
    Namespace namespace;
    EnumConstants enumConstants;
    TypeRef returns;
    Map<String, TypeRef> constraints = Map.of();

    Scope(Scope parent, boolean function) {
        this.parent = parent;
        this.function = function;
    }

    void beginList(int depth, int start, int mark) {
        listDepth = depth;
        listStart = start;
        listMark = mark;
    }

    Symbol bind(String name) {
        for (Scope outer = this; outer != null; outer = outer.parent) {
            if (name.equals(outer.container)) outer.shadowed = true;
        }
        Symbol symbol = values.computeIfAbsent(name, ignored -> new Symbol());
        symbol.owner = this;
        return symbol;
    }

    void bindType(String name, List<String> parameters, TypeRef type) {
        bindType(name, parameters, type, Map.of(), false);
    }

    void bindType(String name, List<String> parameters, TypeRef type, Map<String, TypeRef> defaults, boolean mergeable) {
        var binding = new TypeBinding(this, parameters, type, Map.copyOf(defaults), mergeable);
        types.merge(name, binding, (a, b) -> {
            if (a.mergeable() && b.mergeable() && a.parameters().equals(b.parameters())) {
                return new TypeBinding(this, parameters,
                        new TypeRef.Intersection(type.at(), List.of(a.type(), type)), a.defaults(), true);
            }
            return new TypeBinding(this, List.of(), new TypeRef.Opaque(type.at()));
        });
    }

    /// A namespace reopens its exported type environment. Qualified lookup may only
    /// cross exported names and must stop at the nearest declaration of the root.
    TypeBinding type(String name) {
        int dot = name.indexOf('.');
        String root = dot < 0 ? name : name.substring(0, dot);
        for (Scope current = this; current != null; current = current.parent) {
            TypeBinding binding = current.types.get(name);
            if (binding != null) return binding;
            if (current.namespace != null) {
                binding = current.namespace.types.get(name);
                if (binding != null) return binding;
            }
            if (dot < 0) continue;
            Namespace space = current.namespaces.get(root);
            if (space == null && current.namespace != null) space = current.namespace.nested.get(root);
            if (space != null) return exportedType(space, name, dot + 1);
            if (current.types.containsKey(root)
                    || current.namespace != null && current.namespace.types.containsKey(root)) return null;
        }
        return null;
    }

    private static TypeBinding exportedType(Namespace space, String name, int start) {
        while (space != null) {
            TypeBinding binding = space.types.get(name.substring(start));
            if (binding != null) return binding;
            int dot = name.indexOf('.', start);
            if (dot < 0) break;
            space = space.nested.get(name.substring(start, dot));
            start = dot + 1;
        }
        return null;
    }

    Symbol resolve(String name) {
        return resolve(name, Integer.MAX_VALUE);
    }

    Symbol resolve(String name, int offset) {
        for (Scope current = this; current != null; current = current.parent) {
            Symbol symbol = current.values.get(name);
            if (symbol != null && offset >= symbol.availableFrom) return symbol;
            if (current.namespace != null && current.namespace.exports.contains(name)) {
                Symbol member = new Symbol();
                member.owner = current;
                member.enumeration = current.namespace.enums.get(name);
                member.qualified = true;
                return member;
            }
        }
        return null;
    }

    String qualifiedName(String name, int at) {
        Symbol symbol = resolve(name, at);
        if (symbol == null || !symbol.qualified) return name;
        // The native destructuring pattern initializes earlier local bindings before
        // the namespace properties are published.
        if (at >= symbol.patternStart && at < symbol.patternEnd) return name;
        return symbol.owner.parameter + "." + name;
    }

    /// A function body owns var bindings separately from its parameter environment.
    Scope varScope() {
        Scope scope = this;
        while (!scope.body && !scope.function && scope.parent != null) scope = scope.parent;
        return scope;
    }

    Scope functionScope() {
        Scope scope = this;
        while (!scope.function && scope.parent != null) scope = scope.parent;
        return scope;
    }
}
