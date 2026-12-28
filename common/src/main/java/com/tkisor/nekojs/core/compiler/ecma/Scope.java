package com.tkisor.nekojs.core.compiler.ecma;

import com.tkisor.nekojs.core.types.TypeRef;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/// Value and type bindings are distinct. Only exported members survive a reopened namespace.
final class Scope {
    record TypeBinding(Scope owner, List<String> parameters, TypeRef type) {}
    record Signature(Scope owner, List<TypeRef> parameters, TypeRef returns) {}

    static final class Symbol {
        boolean schema;
        boolean overloaded;
        boolean declared;
        boolean exported;
        boolean qualified;
        int availableFrom;
        Signature signature;
        TypeRef annotation;
        Scope owner;
    }

    static final class Namespace {
        final Set<String> exports = new HashSet<>();
        final Map<String, Namespace> nested = new HashMap<>();
    }

    final Scope parent;
    final Map<String, Symbol> values = new HashMap<>();
    final Map<String, TypeBinding> types = new HashMap<>();
    final Map<String, Namespace> namespaces = new HashMap<>();
    final boolean function;
    boolean runtime;
    String container;
    String parameter;
    boolean shadowed;
    int superCalls;
    Namespace namespace;
    EnumConstants enumConstants;
    TypeRef returns;

    Scope(Scope parent, boolean function) {
        this.parent = parent;
        this.function = function;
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
        types.merge(name, new TypeBinding(this, parameters, type),
                (a, b) -> new TypeBinding(this, List.of(), new TypeRef.Opaque(type.at())));
    }

    TypeBinding type(String name) {
        for (Scope current = this; current != null; current = current.parent) {
            TypeBinding binding = current.types.get(name);
            if (binding != null) return binding;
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
                member.qualified = true;
                return member;
            }
        }
        return null;
    }

    String qualifiedName(String name, int at) {
        Symbol symbol = resolve(name, at);
        return symbol != null && symbol.qualified ? symbol.owner.parameter + "." + name : name;
    }

    Scope functionScope() {
        Scope scope = this;
        while (!scope.function && scope.parent != null) scope = scope.parent;
        return scope;
    }
}
