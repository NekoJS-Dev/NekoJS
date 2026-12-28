package com.tkisor.nekojs.core.types;

import java.util.List;

/// Immutable data-only type syntax. Named edges are resolved in the declaring scope, never by
/// expanding recursive declarations into trees. Opaque nodes do not establish a contract.
public sealed interface TypeRef {
    int at();

    record Named(int at, String name, List<TypeRef> arguments) implements TypeRef {
        public Named { arguments = List.copyOf(arguments); }
    }
    record Literal(int at, Object value) implements TypeRef {}
    record Array(int at, TypeRef element) implements TypeRef {}
    record Tuple(int at, List<TypeRef> items) implements TypeRef {
        public Tuple { items = List.copyOf(items); }
    }
    record Field(int at, String name, TypeRef type, boolean optional) {}
    record Shape(int at, List<Field> fields) implements TypeRef {
        public Shape { fields = List.copyOf(fields); }
    }
    record Union(int at, List<TypeRef> choices) implements TypeRef {
        public Union { choices = List.copyOf(choices); }
    }
    record Intersection(int at, List<TypeRef> parts) implements TypeRef {
        public Intersection { parts = List.copyOf(parts); }
    }
    record Enumeration(int at, String name, List<Object> values) implements TypeRef {
        public Enumeration { values = List.copyOf(values); }
    }
    record Opaque(int at) implements TypeRef {}
}
