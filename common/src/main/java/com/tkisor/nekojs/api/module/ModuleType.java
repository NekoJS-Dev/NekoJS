package com.tkisor.nekojs.api.module;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/// A type at a module declaration site, independent of the implementation and target languages.
/// Frontends may supply additional immutable shapes. Backends decide how to project them.
/// Named references keep recursive declarations finite.
public interface ModuleType {
    /// Enumerates direct type operands, without resolving named definitions. Plugin shapes
    /// can participate in traversal by supplying their own operands here.
    default void forEachChild(Consumer<? super ModuleType> sink) {}

    /// Visits the root and all reachable type expressions once by identity, including
    /// shared nodes or cycles contributed by a frontend. No recursion depth is required.
    static void visit(ModuleType root, Consumer<? super ModuleType> action) {
        Objects.requireNonNull(action, "action");
        var seen = Collections.newSetFromMap(new IdentityHashMap<ModuleType, Boolean>());
        var pending = new ArrayDeque<ModuleType>();
        pending.add(root);
        while (!pending.isEmpty()) {
            ModuleType type = pending.removeFirst();
            if (seen.add(type)) {
                action.accept(type);
                type.forEachChild(pending::addLast);
            }
        }
    }

    enum Primitive implements ModuleType {
        ANY, UNKNOWN, NEVER, VOID, NULL, UNDEFINED, BOOLEAN, INT, NUMBER, BIGINT, STRING, SYMBOL, OBJECT
    }

    record Named(String name, List<ModuleType> arguments) implements ModuleType {
        public Named {
            ModuleNames.requireName(name);
            arguments = List.copyOf(arguments);
        }

        public Named(String name) {
            this(name, List.of());
        }

        @Override
        public void forEachChild(Consumer<? super ModuleType> sink) {
            arguments.forEach(sink);
        }
    }

    record Array(ModuleType element) implements ModuleType {
        public Array {
            Objects.requireNonNull(element, "element");
        }

        @Override
        public void forEachChild(Consumer<? super ModuleType> sink) {
            sink.accept(element);
        }
    }

    /// Fixed prefix, optional suffix and an optional spread type such as Array<T>.
    record Tuple(List<ModuleType> items, int required, ModuleType rest) implements ModuleType {
        public Tuple {
            items = List.copyOf(items);
            if (required < 0 || required > items.size()) throw new IllegalArgumentException("Invalid tuple arity");
        }

        public Tuple(List<ModuleType> items) {
            this(items, items.size(), null);
        }

        @Override
        public void forEachChild(Consumer<? super ModuleType> sink) {
            items.forEach(sink);
            if (rest != null) sink.accept(rest);
        }
    }

    record Union(List<ModuleType> members) implements ModuleType {
        public Union {
            members = List.copyOf(members);
        }

        @Override
        public void forEachChild(Consumer<? super ModuleType> sink) {
            members.forEach(sink);
        }
    }

    record Intersection(List<ModuleType> members) implements ModuleType {
        public Intersection {
            members = List.copyOf(members);
        }

        @Override
        public void forEachChild(Consumer<? super ModuleType> sink) {
            members.forEach(sink);
        }
    }

    record Literal(Object value) implements ModuleType {
        public Literal {
            if (!(value instanceof String || value instanceof Boolean
                    || value instanceof Integer || value instanceof Long || value instanceof Short || value instanceof Byte
                    || value instanceof java.math.BigInteger || value instanceof java.math.BigDecimal
                    || value instanceof Double d && Double.isFinite(d)
                    || value instanceof Float f && Float.isFinite(f))) {
                throw new IllegalArgumentException("Expected a string, boolean or finite immutable numeric literal");
            }
        }
    }

    /// A value may expose properties, callable overloads and constructors simultaneously.
    record Shape(List<Member> members, List<Signature> calls, List<Signature> constructors) implements ModuleType {
        public Shape {
            members = List.copyOf(members);
            calls = List.copyOf(calls);
            constructors = List.copyOf(constructors);
        }

        public Shape(List<Member> members) {
            this(members, List.of(), List.of());
        }

        @Override
        public void forEachChild(Consumer<? super ModuleType> sink) {
            members.forEach(member -> sink.accept(member.type()));
            calls.forEach(call -> call.forEachType(sink));
            constructors.forEach(call -> call.forEachType(sink));
        }
    }

    /// A structural view with selected members replaced. The original type remains available
    /// to backends that preserve authored signatures for the other members.
    record Refined(ModuleType original, Shape view) implements ModuleType {
        public Refined {
            Objects.requireNonNull(original, "original");
            Objects.requireNonNull(view, "view");
        }

        @Override
        public void forEachChild(Consumer<? super ModuleType> sink) {
            sink.accept(original);
            sink.accept(view);
        }
    }

    record Member(String name, ModuleType type, boolean optional, boolean readonly, boolean isStatic) {
        public Member {
            ModuleNames.requireName(name);
            Objects.requireNonNull(type, "type");
        }

        public Member(String name, ModuleType type) {
            this(name, type, false, false, false);
        }
    }

    /// Variadic parameters hold the element type, before target-specific rest syntax is applied.
    record Parameter(String name, ModuleType type, boolean optional, boolean variadic) {
        public Parameter {
            ModuleNames.requireName(name);
            Objects.requireNonNull(type, "type");
        }
    }

    record Signature(List<String> typeParameters, List<Parameter> parameters, ModuleType returns) {
        public Signature {
            typeParameters = List.copyOf(typeParameters);
            parameters = List.copyOf(parameters);
            Objects.requireNonNull(returns, "returns");
        }

        public Signature(List<Parameter> parameters, ModuleType returns) {
            this(List.of(), parameters, returns);
        }

        /// Minimum number of positional arguments. A default before a required argument
        /// still occupies its position, and a trailing variadic parameter accepts no values.
        public int minimumArity() {
            for (int i = parameters.size() - 1; i >= 0; i--) {
                var parameter = parameters.get(i);
                if (!parameter.optional() && !parameter.variadic()) return i + 1;
            }
            return 0;
        }

        private void forEachType(Consumer<? super ModuleType> sink) {
            parameters.forEach(parameter -> sink.accept(parameter.type()));
            sink.accept(returns);
        }
    }

    /// Overloads are kept in declaration order.
    record Function(List<Signature> signatures) implements ModuleType {
        public Function {
            signatures = List.copyOf(signatures);
            if (signatures.isEmpty()) throw new IllegalArgumentException("Expected a callable signature");
        }

        public Function(Signature signature) {
            this(List.of(signature));
        }

        @Override
        public void forEachChild(Consumer<? super ModuleType> sink) {
            signatures.forEach(call -> call.forEachType(sink));
        }
    }

    /// Construction and ordinary calls are distinct. The instance refers to a named type definition.
    record Constructor(Named instance, List<Signature> signatures) implements ModuleType {
        public Constructor {
            Objects.requireNonNull(instance, "instance");
            signatures = List.copyOf(signatures);
        }

        @Override
        public void forEachChild(Consumer<? super ModuleType> sink) {
            sink.accept(instance);
            signatures.forEach(call -> call.forEachType(sink));
        }
    }
}
