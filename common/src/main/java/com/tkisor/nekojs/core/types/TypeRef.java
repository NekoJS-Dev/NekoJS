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
    record Tuple(int at, List<TypeRef> items, int required, TypeRef rest) implements TypeRef {
        public Tuple {
            items = List.copyOf(items);
            if (required < 0 || required > items.size()) throw new IllegalArgumentException("Invalid tuple arity");
        }
    }
    record Parameter(String name, TypeRef type, boolean optional, boolean variadic) {}
    record Callable(int at, List<String> typeParameters, List<Parameter> parameters, TypeRef returns) implements TypeRef {
        public Callable {
            typeParameters = List.copyOf(typeParameters);
            parameters = List.copyOf(parameters);
        }
    }
    record Field(int at, String name, TypeRef type, boolean optional, boolean readonly, boolean isStatic) {
        public Field(int at, String name, TypeRef type, boolean optional, boolean readonly) {
            this(at, name, type, optional, readonly, false);
        }
    }
    record Shape(int at, List<Field> fields, List<Callable> calls, List<Callable> constructors) implements TypeRef {
        public Shape {
            fields = List.copyOf(fields);
            calls = List.copyOf(calls);
            constructors = List.copyOf(constructors);
        }
        public Shape(int at, List<Field> fields) {
            this(at, fields, List.of(), List.of());
        }
    }
    record Union(int at, List<TypeRef> choices) implements TypeRef {
        public Union { choices = List.copyOf(choices); }
    }
    record Intersection(int at, List<TypeRef> parts) implements TypeRef {
        public Intersection { parts = List.copyOf(parts); }
    }
    record Template(int at, List<TypeRef> parts) implements TypeRef {
        public Template { parts = List.copyOf(parts); }
    }
    record Enumeration(int at, String name, List<Object> values) implements TypeRef {
        public Enumeration { values = List.copyOf(values); }
    }
    record Opaque(int at) implements TypeRef {}
}
