package com.tkisor.nekojs.core.compiler;

import com.tkisor.nekojs.api.JavaMemberIndex;
import com.tkisor.nekojs.api.event.EventSchemaRegistry;
import com.tkisor.nekojs.api.event.ManagedCallbackSchemaRegistry;
import com.tkisor.nekojs.api.event.ScriptBindingSchema;
import com.tkisor.nekojs.core.reflect.FunctionalInterfaceResolver;

import java.lang.reflect.Method;
import java.lang.reflect.Type;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.tkisor.nekojs.NekoJS;
import graal.graalvm.polyglot.proxy.ProxyObject;

public final class EventCallbackSourceValidator {

    private EventCallbackSourceValidator() {}

    public static void validate(Path file, String source, ScriptBindingSchema.View view) {
        validate(file, source, view, new ScriptSourcePreflight.ParsedSource(source));
    }

    static void validate(Path file, String source, ScriptBindingSchema.View view,
                         ScriptSourcePreflight.ParsedSource parsed) {
        if (file == null || source == null || source.isEmpty()) return;
        Map<String, ScriptBindingSchema.BindingMembers> schema = ScriptBindingSchema.schemaForPath(file, view);
        if (schema.isEmpty()) return;

        ValNode.Block ast;
        try {
            ast = parsed.ast();
        } catch (Exception e) {
            // ValParser is a simplified parser: static checking is not possible if the script
            // contains unsupported syntax. Do not silent—log at least one warning so the user
            // knows this file is not protected by preflight.
            NekoJS.LOGGER.warn(
                    "Event preflight skipped for {}: source not parseable by ValParser ({}: {})",
                    file, e.getClass().getSimpleName(), e.getMessage());
            return;
        }

        Set<String> reported = new HashSet<>();
        scanNode(ast, schema, file, source, reported, view);
    }

    private static void scanNode(ValNode node,
                                  Map<String, ScriptBindingSchema.BindingMembers> schema,
                                  Path file, String source, Set<String> reported,
                                  ScriptBindingSchema.View view) {
        if (node == null) return;
        if (node instanceof ValNode.CallExpr call) {
            if (call.callee() instanceof ValNode.MemberAccess access
                    && access.object() instanceof ValNode.Identifier ident
                    && schema.containsKey(ident.name())) {
                        checkCallbackArgs(call, ident.name(), schema, file, source, reported, view);
            }
        }
        node.forEachChild(child -> scanNode(child, schema, file, source, reported, view));
    }

    /**
     * Checks the members an event callback uses, taking the union of the reflected schema and
     * platform reflection.
     *
     * <p>Reflected fields ({@link ManagedCallbackSchemaRegistry}, derived from the runtime
     * {@code EventGroup} by {@code EventContractReflector}) are the payload views every platform
     * promises, so they are allowed even when a specific platform event class fails to reflect
     * the member. Platform reflection collections ({@code EventSchemaRegistry} →
     * {@link JavaMemberIndex}) cover every visible member of the event class (method names, getter
     * property names and field names), so method forms such as {@code e.getServer()} are not
     * reported as errors.
     *
     * <p>Bindings can also accept callbacks, such as builder configuration methods. Their input
     * types are derived from the functional interface's abstract method, including generic
     * substitutions. Only inputs with known concrete types are checked; unresolved inputs
     * remain unknown rather than being inferred from the callback's return type.
     */
    private static void checkCallbackArgs(ValNode.CallExpr call, String group,
                                          Map<String, ScriptBindingSchema.BindingMembers> schema,
                                          Path file, String src, Set<String> reported,
                                          ScriptBindingSchema.View view) {
        String member = ((ValNode.MemberAccess) call.callee()).member();
        for (int argIndex = 0; argIndex < call.args().size(); argIndex++) {
            ValNode arg = call.args().get(argIndex);
            List<String> params = null;
            List<ValNode> body = null;
            if (arg instanceof ValNode.ArrowFunc af) { params = af.params(); body = af.body(); }
            else if (arg instanceof ValNode.FuncDecl fd) { params = fd.params(); body = fd.body(); }
            if (params == null || params.isEmpty()) continue;

            ManagedCallbackSchemaRegistry.CallbackSchema managed =
                    ManagedCallbackSchemaRegistry.resolve(group, member);
            Class<?> eventClass = EventSchemaRegistry.resolve(group, member);

            String displayName;
            Map<String, Set<Class<?>>> callbackParamTypes = Map.of();
            if (managed != null) {
                displayName = managed.displayName();
            } else if (eventClass != null && eventClass != Object.class) {
                displayName = eventClass.getSimpleName();
            } else {
                callbackParamTypes = callbackParamTypes(schema, group, member, call.args().size(), argIndex, params);
                if (callbackParamTypes.isEmpty()) continue;
                Set<Class<?>> first = callbackParamTypes.values().iterator().next();
                displayName = SourceValidationReporter.classNames(first);
            }

            Env env = new Env();
            for (ValNode s : body) {
                collectDecls(s, params.getFirst(), env);
            }
            TypeContext context = new TypeContext(managed, eventClass, group, displayName,
                    callbackParamTypes, file, src, reported, view);
            for (ValNode s : body) {
                resolveStatement(s, params.getFirst(), env, context);
            }
        }
    }

    /** Derives callback inputs from the native SAM signature, substituting declared interface arguments. */
    private static Map<String, Set<Class<?>>> callbackParamTypes(
            Map<String, ScriptBindingSchema.BindingMembers> schema, String group, String member,
            int argCount, int argIndex, List<String> params) {
        ScriptBindingSchema.BindingMembers binding = schema.get(group);
        Map<String, Set<Class<?>>> out = new HashMap<>();
        for (Class<?> valueClass : binding.valueClasses()) {
            List<Method> candidates = JavaMemberIndex.exposedMembersOf(valueClass).methods().get(member);
            if (candidates == null) continue;
            for (Method candidate : candidates) {
                int fixed = candidate.getParameterCount();
                if (candidate.isVarArgs() ? argCount < fixed - 1 : argCount != fixed) continue;
                if (argIndex >= fixed) continue;
                Type declared = candidate.getGenericParameterTypes()[argIndex];
                FunctionalInterfaceResolver.Signature sam = FunctionalInterfaceResolver.resolve(declared);
                if (sam == null) continue;
                for (int index = 0; index < params.size() && index < sam.parameterTypes().size(); index++) {
                    Class<?> inputClass = FunctionalInterfaceResolver.rawClass(sam.parameterTypes().get(index));
                    if (inputClass != null && inputClass != Object.class) {
                        out.computeIfAbsent(params.get(index), ignored -> new LinkedHashSet<>()).add(inputClass);
                    }
                }
            }
        }
        return out;
    }

    // ==================== Lexical environment: const aliases and constant strings ====================

    /** Block-scoped lexical binding: only const bindings whose initializer can be evaluated directly
     *  (payload alias, string literal, or forwarding another variable). */
    private sealed interface Binding permits Binding.Alias, Binding.ConstantString, Binding.Unknown {
        record Alias(String target) implements Binding {}
        record ConstantString(String value) implements Binding {}
        record Unknown() implements Binding {}
    }

    private static final class Env {
        private final Map<String, Binding> bindings = new HashMap<>();

        Binding lookup(String name) {
            return bindings.get(name);
        }

        void put(String name, Binding binding) {
            bindings.put(name, binding);
        }
    }

    private static void collectDecls(ValNode node, String param, Env env) {
        if (node == null) return;
        if (node instanceof ValNode.VarDecl decl) {
            if (decl.kind() == ValNode.DeclarationKind.CONST) {
                env.put(decl.name(), constBindingOf(decl.init()));
            } else {
                env.put(decl.name(), new Binding.Unknown());
            }
        }
        node.forEachChild(child -> collectDecls(child, param, env));
    }

    private static Binding constBindingOf(ValNode init) {
        if (init instanceof ValNode.Identifier id) {
            return new Binding.Alias(id.name());
        }
        if (init instanceof ValNode.StringLiteral literal) {
            return new Binding.ConstantString(literal.value());
        }
        return new Binding.Unknown();
    }

    /** Resolves a computed key to a string literal or a const string variable. Returns null when
     *  the key cannot be determined statically. */
    private static String resolveStringKey(ValNode key, Env env) {
        if (key instanceof ValNode.StringLiteral literal) {
            return literal.value();
        }
        if (key instanceof ValNode.Identifier id) {
            Binding b = env.lookup(id.name());
            if (b instanceof Binding.ConstantString cs) {
                return cs.value();
            }
        }
        return null;
    }

    // ==================== Expression type flow ====================

    /** Result of resolving an expression: a set of known Java types (empty means no concrete type,
     *  and nothing is reported), a set of API member names, or unknown. */
    private sealed interface ResolvedValue permits ResolvedValue.JavaTypes, ResolvedValue.NamedMembers, ResolvedValue.Unknown {
        sealed interface NamedMembers extends ResolvedValue permits ApiMembers, WideApiMembers {
            Set<String> memberNames();
        }
        record JavaTypes(Set<Class<?>> classes) implements ResolvedValue {}
        record ApiMembers(Set<String> memberNames) implements NamedMembers {}
        /** Union of root members (contract fields plus reflected members). Checked by member name only;
         *  types are not resolved further. */
        record WideApiMembers(Set<String> memberNames) implements NamedMembers {}
        record Unknown() implements ResolvedValue {}
    }

    /** Check context: the contract schema, the platform event class, parameter types of non-event
     *  callbacks, and the report sink. */
    private static final class TypeContext {
        final ManagedCallbackSchemaRegistry.CallbackSchema managed;
        final Class<?> eventClass;
        final String group;
        final String displayName;
        /** Non-event callback parameter name -> types derived from its signature. Always an empty map
         *  on the event path. */
        final Map<String, Set<Class<?>>> callbackParamTypes;
        final Path file;
        final String source;
        final Set<String> reported;
        final ScriptBindingSchema.View schemaView;

        TypeContext(ManagedCallbackSchemaRegistry.CallbackSchema managed, Class<?> eventClass,
                     String group, String displayName, Map<String, Set<Class<?>>> callbackParamTypes,
                     Path file, String source, Set<String> reported, ScriptBindingSchema.View schemaView) {
            this.managed = managed;
            this.eventClass = eventClass;
            this.group = group;
            this.displayName = displayName;
            this.callbackParamTypes = callbackParamTypes;
            this.file = file;
            this.source = source;
            this.reported = reported;
            this.schemaView = schemaView;
        }
    }

    private static void resolveStatement(ValNode node, String param, Env env, TypeContext context) {
        if (node == null) return;
        resolveExpr(node, param, env, context);
        node.forEachChild(child -> resolveStatement(child, param, env, context));
    }

    /** Resolves an expression and returns its type flow, reporting any unknown member access found
     *  in it. */
    private static ResolvedValue resolveExpr(ValNode node, String param, Env env, TypeContext context) {
        if (node instanceof ValNode.Identifier id) {
            // Parameter of a non-event callback (derived from the signature). Checked before the event root
            // type; the two paths never occur together
            Set<Class<?>> typed = context.callbackParamTypes.get(id.name());
            if (typed != null && !typed.isEmpty()) {
                return new ResolvedValue.JavaTypes(typed);
            }
            if (param.equals(id.name())) {
                return rootValue(context);
            }
            Binding b = env.lookup(id.name());
            if (b instanceof Binding.Alias alias) {
                if (alias.target().equals(param)) {
                    return rootValue(context);
                }
                Set<Class<?>> aliasTyped = context.callbackParamTypes.get(alias.target());
                if (aliasTyped != null && !aliasTyped.isEmpty()) {
                    return new ResolvedValue.JavaTypes(aliasTyped);
                }
                return new ResolvedValue.Unknown();
            }
            return new ResolvedValue.Unknown();
        }
        if (node instanceof ValNode.StringLiteral || node instanceof ValNode.ArrowFunc || node instanceof ValNode.FuncDecl) {
            return new ResolvedValue.Unknown();
        }
        if (node instanceof ValNode.MemberAccess access) {
            ResolvedValue obj = resolveExpr(access.object(), param, env, context);
            return resolveMemberAccess(obj, access.member(), access.start(), access.bracket(), context);
        }
        if (node instanceof ValNode.ComputedMemberAccess computed) {
            String key = resolveStringKey(computed.key(), env);
            if (key == null) {
                // Dynamic key at runtime: nothing can be proven statically, so nothing is reported
                return new ResolvedValue.Unknown();
            }
            ResolvedValue obj = resolveExpr(computed.object(), param, env, context);
            return resolveMemberAccess(obj, key, computed.start(), true, context);
        }
        if (node instanceof ValNode.CallExpr call) {
            if (call.callee() instanceof ValNode.MemberAccess access) {
                ResolvedValue obj = resolveExpr(access.object(), param, env, context);
                if (obj instanceof ResolvedValue.Unknown) {
                    return new ResolvedValue.Unknown();
                }
                return resolveCall(obj, access.member(), call.args().size(), access.start(), context);
            }
            if (call.callee() instanceof ValNode.ComputedMemberAccess computed) {
                String key = resolveStringKey(computed.key(), env);
                if (key == null) {
                    // Dynamic key at runtime: nothing can be proven statically, so nothing is reported
                    return new ResolvedValue.Unknown();
                }
                ResolvedValue obj = resolveExpr(computed.object(), param, env, context);
                if (obj instanceof ResolvedValue.Unknown) {
                    return new ResolvedValue.Unknown();
                }
                return resolveCall(obj, key, call.args().size(), computed.start(), context);
            }
            return new ResolvedValue.Unknown();
        }
        if (node instanceof ValNode.VarDecl decl) {
            if (decl.init() != null) {
                return resolveExpr(decl.init(), param, env, context);
            }
            return new ResolvedValue.Unknown();
        }
        if (node instanceof ValNode.Block b) {
            for (ValNode s : b.stmts()) resolveStatement(s, param, env, context);
            return new ResolvedValue.Unknown();
        }
        return new ResolvedValue.Unknown();
    }

    private static ResolvedValue rootValue(TypeContext context) {
        // Members of a ProxyObject payload are dynamic, for example the registry_types sugar methods of
        // RegistryEventJS. Reflection only sees the interface methods, and the member table the
        // contract reflector derives from it is just as incomplete, so checking against the static
        // table would report every sugar method as "not in RegistryEventJS". Unknown is returned for
        // the whole value when dynamic members cannot be known statically (when in doubt, do not
        // report); a runtime getMember failure carries its own member catalog, so message quality
        // does not drop.
        if (context.eventClass != null
                && ProxyObject.class.isAssignableFrom(context.eventClass)) {
            return new ResolvedValue.Unknown();
        }
        Set<Class<?>> classes = new LinkedHashSet<>();
        if (context.eventClass != null && context.eventClass != Object.class) {
            classes.add(context.eventClass);
        }
        Set<String> apiMembers = new LinkedHashSet<>();
        if (context.managed != null) {
            apiMembers.addAll(context.managed.memberNames());
        }
        // Both sources empty means the callback parameter type is completely unknown, so Unknown must be
        // returned. An empty WideApiMembers set contains no member at all, so it would turn every
        // member access in the callback into an error report; that is one of the root causes of the
        // false reports on DynamicRegistry builder callbacks.
        if (classes.isEmpty() && apiMembers.isEmpty()) {
            return new ResolvedValue.Unknown();
        }
        if (!classes.isEmpty() && apiMembers.isEmpty()) {
            return new ResolvedValue.JavaTypes(classes);
        }
        if (classes.isEmpty()) {
            return new ResolvedValue.ApiMembers(apiMembers);
        }
        // Union of contract fields and reflected members. Contract fields pass as API members, and
        // reflected members are checked by Java class. When both are present the check uses the wide
        // set, matching how root members are checked.
        Set<String> wide = new LinkedHashSet<>(apiMembers);
        for (Class<?> c : classes) {
            wide.addAll(JavaMemberIndex.propertyMembersOf(c));
        }
        return new ResolvedValue.WideApiMembers(wide);
    }

    private static ResolvedValue resolveMemberAccess(ResolvedValue obj, String member, int offset, boolean bracket, TypeContext context) {
        if (obj instanceof ResolvedValue.JavaTypes javaTypes) {
            Set<Class<?>> classes = javaTypes.classes();
            if (classes.isEmpty()) {
                return new ResolvedValue.Unknown();
            }
            List<Class<?>> nextClasses = new ArrayList<>();
            boolean anyKnown = false;
            for (Class<?> c : classes) {
                JavaMemberIndex.ExposedMembers exposed = JavaMemberIndex.exposedMembersOf(c);
                if (exposed.hasMember(member)) {
                    anyKnown = true;
                    for (Type type : exposed.propertyTypes(member)) {
                        nextClasses.addAll(JavaMemberIndex.typeClasses(type));
                    }
                }
            }
            if (!anyKnown) {
                if (context.reported.add(member)) {
                    Set<String> known = new LinkedHashSet<>();
                    for (Class<?> c : classes) {
                        JavaMemberIndex.ExposedMembers exposed = JavaMemberIndex.exposedMembersOf(c);
                        known.addAll(exposed.methods().keySet());
                        known.addAll(exposed.propertyGetters().keySet());
                        known.addAll(exposed.fields().keySet());
                    }
                    reportUnknownMember(context, offset, member, known, true);
                }
                return new ResolvedValue.Unknown();
            }
            return new ResolvedValue.JavaTypes(new LinkedHashSet<>(nextClasses));
        }
        if (obj instanceof ResolvedValue.NamedMembers named) {
            if (!named.memberNames().contains(member) && context.reported.add(member)) {
                reportUnknownMember(context, offset, member, named.memberNames(), true);
            }
            // API symbol / wide root members carry no deeper type information, so chained access is not resolved.
            return new ResolvedValue.Unknown();
        }
        return new ResolvedValue.Unknown();
    }

    private static ResolvedValue resolveCall(ResolvedValue obj, String member, int argCount, int offset, TypeContext context) {
        if (obj instanceof ResolvedValue.JavaTypes javaTypes) {
            Set<Class<?>> classes = javaTypes.classes();
            if (classes.isEmpty()) {
                return new ResolvedValue.Unknown();
            }
            List<Class<?>> nextClasses = new ArrayList<>();
            boolean anyKnown = false;
            for (Class<?> c : classes) {
                JavaMemberIndex.ExposedMembers exposed = JavaMemberIndex.exposedMembersOf(c);
                List<Type> returns = exposed.callReturnTypes(member, argCount);
                if (!returns.isEmpty()) {
                    anyKnown = true;
                    for (Type t : returns) {
                        nextClasses.addAll(JavaMemberIndex.typeClasses(t));
                    }
                }
            }
            if (!anyKnown) {
                if (context.reported.add(member)) {
                    Set<String> known = new LinkedHashSet<>();
                    for (Class<?> c : classes) {
                        known.addAll(JavaMemberIndex.exposedMembersOf(c).methods().keySet());
                    }
                    reportUnknownMember(context, offset, member, known, true);
                }
                return new ResolvedValue.Unknown();
            }
            return new ResolvedValue.JavaTypes(new LinkedHashSet<>(nextClasses));
        }
        if (obj instanceof ResolvedValue.NamedMembers named) {
            if (!named.memberNames().contains(member) && context.reported.add(member)) {
                reportUnknownMember(context, offset, member, named.memberNames(), false);
            }
            return new ResolvedValue.Unknown();
        }
        return new ResolvedValue.Unknown();
    }

    private static void reportUnknownMember(TypeContext context, int offset, String member,
                                            Set<String> knownMembers, boolean includeSuggestion) {
        String suffix = includeSuggestion
                ? SourceValidationReporter.suggestion(knownMembers, member, ". ")
                : "";
        SourceValidationReporter.report(
                context.file, context.source, offset, 0,
                context.group + " callback: '" + member + "' not in " + context.displayName + suffix,
                "event-cb-preflight", context.schemaView,
                "Event callback preflight report failed");
    }
}
