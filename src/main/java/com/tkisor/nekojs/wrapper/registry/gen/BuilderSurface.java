package com.tkisor.nekojs.wrapper.registry.gen;
//~ mc_legacy_api

import com.tkisor.nekojs.wrapper.ScriptValueCoercion;
import graal.graalvm.polyglot.Value;
import graal.graalvm.polyglot.proxy.ProxyExecutable;
import graal.graalvm.polyglot.proxy.ProxyObject;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;
import java.lang.reflect.Array;

/// Routes script property writes and explicit setter calls through the same validation
/// and normalization. Nested configuration callbacks also receive wrapped builders.
public final class BuilderSurface implements ProxyObject {

    private final Object builder;
    private final RegistryBuilderContract contract;

    private BuilderSurface(Object builder) {
        this.builder = builder;
        this.contract = RegistryBuilderContract.of(builderClass(builder));
    }

    /** Wraps a builder (the builder type must be a {@link RegistryObjectBuilder} subclass). */
    public static BuilderSurface of(Object builder) {
        return new BuilderSurface(builder);
    }

    /**
     * Returns the raw object when value is a builder wrapped by this surface, and value unchanged
     * otherwise. Used to unwrap arguments.
     */
    public static Object unwrap(Object value) {
        if (value instanceof CallableBuilderProperty property) return property.nested.builder;
        return value instanceof BuilderSurface surface ? surface.builder : value;
    }

    @SuppressWarnings("unchecked")
    private static Class<? extends RegistryObjectBuilder<?>> builderClass(Object builder) {
        return (Class<? extends RegistryObjectBuilder<?>>) builder.getClass();
    }

    /**
     * The wrapped raw builder, used by the Java side for collection and registration; the script
     * surface never touches it.
     */
    public Object target() {
        return builder;
    }

    // ---- ProxyObject: member catalog ----

    @Override
    public Object getMember(String name) {
        RegistryBuilderContract.Member member = contract.member(name);
        if (member == null) {
            throw new IllegalArgumentException(
                    builderTypeName() + " has no member '" + name + "'; known: " + contract.memberNames());
        }
        return switch (member.kind()) {
            case WRITABLE_PROPERTY, READ_ONLY_PROPERTY -> readProperty(member);
            case METHOD -> new MethodMember(member);
        };
    }

    @Override
    public boolean hasMember(String name) {
        return contract.member(name) != null;
    }

    @Override
    public Object getMemberKeys() {
        return contract.memberNames().toArray();
    }

    /** Writes a property: forwards to the same setter method the explicit setter uses. */
    @Override
    public void putMember(String name, Value value) {
        RegistryBuilderContract.Member member = contract.member(name);
        if (member == null) {
            throw new IllegalArgumentException(
                    builderTypeName() + " has no member '" + name + "'; known: " + contract.memberNames());
        }
        if (member.kind() != RegistryBuilderContract.MemberKind.WRITABLE_PROPERTY) {
            throw new IllegalArgumentException("'" + name + "' on " + builderTypeName() + " is "
                    + (member.kind() == RegistryBuilderContract.MemberKind.READ_ONLY_PROPERTY
                            ? "read-only (final identity or derived)"
                            : "a method, not a writable property")
                    + "; writable: " + writableNames());
        }
        invokeSetter(member, value);
    }

    @Override
    public boolean removeMember(String name) {
        return false;
    }

    // ---- Property access ----

    private Object readProperty(RegistryBuilderContract.Member member) {
        // Getter or final identity field; contract.readMember handles both and puts the member name in the exception.
        Object result = wrapResult(contract.readMember(builder, member));
        return result instanceof BuilderSurface nested && !member.overloads().isEmpty()
                ? new CallableBuilderProperty(nested, new MethodMember(member)) : result;
    }

    /** A nested builder can expose both property access and its parent's configuration callback. */
    private record CallableBuilderProperty(BuilderSurface nested, ProxyExecutable configure)
            implements ProxyObject, ProxyExecutable {
        @Override public Object execute(Value... arguments) { return configure.execute(arguments); }
        @Override public Object getMember(String name) { return nested.getMember(name); }
        @Override public Object getMemberKeys() { return nested.getMemberKeys(); }
        @Override public boolean hasMember(String name) { return nested.hasMember(name); }
        @Override public void putMember(String name, Value value) { nested.putMember(name, value); }
        @Override public boolean removeMember(String name) { return false; }
    }

    private void invokeSetter(RegistryBuilderContract.Member member, Value value) {
        try {
            member.setter().invoke(builder, coerce(value, member.setter().getParameterTypes()[0], member.name()));
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("cannot write '" + member.name() + "' of " + builderTypeName(), e);
        } catch (InvocationTargetException e) {
            throw ScriptValueCoercion.asInvocationError(member.name(), e);
        }
    }

    private List<String> writableNames() {
        List<String> names = new ArrayList<>();
        contract.members().forEach(member -> {
            if (member.kind() == RegistryBuilderContract.MemberKind.WRITABLE_PROPERTY) {
                names.add(member.name());
            }
        });
        return names;
    }

    private String builderTypeName() {
        return builder.getClass().getSimpleName();
    }

    // ---- Method members, including explicit setters ----

    private final class MethodMember implements ProxyExecutable {

        private final RegistryBuilderContract.Member member;

        MethodMember(RegistryBuilderContract.Member member) {
            this.member = member;
        }

        @Override
        public Object execute(Value... args) {
            BoundCall call = resolveOverload(args);
            if (call == null) {
                List<String> shapes = new ArrayList<>();
                member.overloads().forEach(overload -> shapes.add(signature(overload)));
                throw new IllegalArgumentException(member.name() + " on " + builderTypeName()
                        + " expects " + shapes + " but got " + args.length + " argument(s)");
            }
            try {
                return wrapResult(call.method().invoke(builder, call.arguments()));
            } catch (IllegalAccessException e) {
                throw new IllegalStateException("cannot invoke '" + member.name() + "' of " + builderTypeName(), e);
            } catch (InvocationTargetException e) {
                throw ScriptValueCoercion.asInvocationError(member.name(), e);
            }
        }

        private record BoundCall(Method method, Object[] arguments) {}

        /// Bind before invoking so a conversion mismatch can fall through to another signature.
        /// Exceptions from the selected builder method must never trigger a second invocation.
        private BoundCall resolveOverload(Value[] args) {
            List<Method> candidates = new ArrayList<>();
            for (Method overload : member.overloads()) {
                int paramCount = overload.getParameterCount();
                if (overload.isVarArgs() ? args.length >= paramCount - 1 : paramCount == args.length) {
                    candidates.add(overload);
                }
            }
            if (candidates.isEmpty()) return null;
            if (candidates.size() > 1) {
                candidates.sort(Comparator.comparing(Method::isVarArgs)
                        .thenComparingInt(method -> conversionCost(method, args)));
            }
            IllegalArgumentException firstMismatch = null;
            for (Method method : candidates) {
                try {
                    return new BoundCall(method, bindArguments(method, args));
                } catch (IllegalArgumentException mismatch) {
                    if (firstMismatch == null) firstMismatch = mismatch;
                }
            }
            throw firstMismatch;
        }

        /// Prefer direct matches to adapted values and catch-all parameters. The contract's
        /// stable declaration order breaks ties and the normal coercion rules decide validity.
        private int conversionCost(Method method, Value[] args) {
            Class<?>[] params = method.getParameterTypes();
            int fixed = method.isVarArgs() ? params.length - 1 : params.length;
            int cost = 0;
            for (int i = 0; i < args.length; i++) {
                Class<?> type = i < fixed ? params[i] : params[fixed].getComponentType();
                Value value = args[i];
                if (type == Object.class) cost += 4;
                else if (value.isString() && type == String.class
                        || value.isBoolean() && (type == boolean.class || type == Boolean.class)
                        || value.isNumber() && (type == int.class || type == Integer.class) && value.fitsInInt()
                        || value.canExecute() && type == Consumer.class
                        || value.isHostObject() && type.isInstance(value.asHostObject())
                        || value.isProxyObject() && type.isInstance(unwrap(value.asProxyObject()))) continue;
                else if (value.isNumber() && (type == long.class || type == Long.class) && value.fitsInLong()) cost++;
                else if (value.isNumber() && (type == double.class || type == Double.class)) cost += 2;
                else cost += 3;
            }
            return cost;
        }

        private Object[] bindArguments(Method method, Value[] args) {
            Class<?>[] params = method.getParameterTypes();
            Object[] bound = new Object[params.length];
            if (method.isVarArgs()) {
                int fixed = params.length - 1;
                for (int i = 0; i < fixed; i++) {
                    bound[i] = coerce(args[i], params[i], member.name() + " arg" + i);
                }
                Class<?> component = params[fixed].getComponentType();
                Object varargs = Array.newInstance(component, args.length - fixed);
                for (int i = fixed; i < args.length; i++) {
                    Array.set(varargs, i - fixed,
                            coerce(args[i], component, member.name() + " arg" + i));
                }
                bound[fixed] = varargs;
                return bound;
            }
            for (int i = 0; i < params.length; i++) {
                bound[i] = coerce(args[i], params[i], member.name() + " arg" + i);
            }
            return bound;
        }

        private String signature(Method method) {
            StringBuilder sb = new StringBuilder(member.name()).append('(');
            Class<?>[] params = method.getParameterTypes();
            for (int i = 0; i < params.length; i++) {
                if (i > 0) {
                    sb.append(", ");
                }
                sb.append(params[i].getSimpleName());
            }
            return sb.append(')').toString();
        }
    }

    // ---- Value conversion ----

    private static Object coerce(Value value, Class<?> target, String what) {
        return ScriptValueCoercion.coerce(value, target, what, BuilderSurface::consumerOf, BuilderSurface::unwrap);
    }

    /** Wraps a JS function as a Java {@link Consumer}. A callback argument that is a wrapped builder is
     * unwrapped and then wrapped in this surface again. */
    private static Consumer<Object> consumerOf(Value function) {
        return argument -> {
            Object wrapped = argument instanceof RegistryObjectBuilder<?> ? BuilderSurface.of(argument) : argument;
            function.execute(wrapped);
        };
    }

    /** Wraps the result in this surface when it is a builder, such as a {@code b.item} child builder or a
     * chained method that returns this. */
    private static Object wrapResult(Object result) {
        if (result instanceof RegistryObjectBuilder<?>) {
            return BuilderSurface.of(result);
        }
        return result;
    }
}
