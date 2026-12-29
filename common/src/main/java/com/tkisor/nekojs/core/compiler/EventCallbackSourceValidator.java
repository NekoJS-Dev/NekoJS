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
            // Report the skipped file so users know preflight could not check it.
            NekoJS.LOGGER.warn(
                    "Event preflight skipped for {}: source not parseable by ValParser ({}: {})",
                    file, e.getClass().getSimpleName(), e.getMessage());
            return;
        }

        Set<String> reported = new HashSet<>();
        scanNode(ast, parsed.bindingFacts(ast), schema, file, source, reported, view);
    }

    private static void scanNode(ValNode node, PreflightBindings bindings,
                                  Map<String, ScriptBindingSchema.BindingMembers> schema,
                                  Path file, String source, Set<String> reported,
                                  ScriptBindingSchema.View view) {
        if (node == null) return;
        if (node instanceof ValNode.CallExpr call) {
            if (call.callee() instanceof ValNode.MemberAccess access
                    && access.object() instanceof ValNode.Identifier ident) {
                String group = bindings.hostName(ident);
                if (group != null && schema.containsKey(group)) {
                    checkCallbackArgs(call, group, schema, file, source, reported, view);
                }
            }
        }
        node.forEachChild(child -> scanNode(child, bindings, schema, file, source, reported, view));
    }

    /// Accepts event members from either the managed schema or the reflected platform class.
    /// For other callbacks, checks only concrete input types resolved from the functional
    /// interface and its type arguments, never inferred from the return type.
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

            TypeContext context = new TypeContext(managed, eventClass, group, displayName, file, src, reported, view);
            Env env = new Env(null);
            if (callbackParamTypes.isEmpty()) {
                env.put(params.getFirst(), new Binding.Input(rootValue(context)));
            } else {
                callbackParamTypes.forEach((name, types) ->
                        env.put(name, new Binding.Input(new ResolvedValue.JavaTypes(types))));
            }
            resolveBody(body, env, context);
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

    private sealed interface Binding {
        record Input(ResolvedValue value) implements Binding {}
        record ConstantString(String value) implements Binding {}
        record Unknown() implements Binding {}
    }

    private static final class Env {
        private final Env parent;
        private final Map<String, Binding> bindings = new HashMap<>();

        Env(Env parent) {
            this.parent = parent;
        }

        Binding lookup(String name) {
            Binding local = bindings.get(name);
            return local != null || parent == null ? local : parent.lookup(name);
        }

        void put(String name, Binding binding) {
            bindings.put(name, binding);
        }
    }

    private static void resolveBody(List<ValNode> body, Env env, TypeContext context) {
        // Only declarations in this scope can shadow its inherited bindings.
        for (ValNode node : body) {
            if (node instanceof ValNode.VarDecl decl) {
                env.put(decl.name(), new Binding.Unknown());
            } else if (node instanceof ValNode.FuncDecl function && !function.name().isEmpty()) {
                env.put(function.name(), new Binding.Unknown());
            }
        }
        for (ValNode node : body) {
            if (node instanceof ValNode.VarDecl decl && decl.kind() == ValNode.DeclarationKind.CONST) {
                if (decl.init() instanceof ValNode.StringLiteral literal) {
                    env.put(decl.name(), new Binding.ConstantString(literal.value()));
                } else if (decl.init() instanceof ValNode.Identifier id) {
                    // Capture the binding itself so shadowing its name cannot redirect an existing alias.
                    Binding target = env.lookup(id.name());
                    if (target != null) env.put(decl.name(), target);
                }
            }
        }
        for (ValNode node : body) resolveStatement(node, env, context);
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

    private static final class TypeContext {
        final ManagedCallbackSchemaRegistry.CallbackSchema managed;
        final Class<?> eventClass;
        final String group;
        final String displayName;
        final Path file;
        final String source;
        final Set<String> reported;
        final ScriptBindingSchema.View schemaView;

        TypeContext(ManagedCallbackSchemaRegistry.CallbackSchema managed, Class<?> eventClass,
                     String group, String displayName,
                     Path file, String source, Set<String> reported, ScriptBindingSchema.View schemaView) {
            this.managed = managed;
            this.eventClass = eventClass;
            this.group = group;
            this.displayName = displayName;
            this.file = file;
            this.source = source;
            this.reported = reported;
            this.schemaView = schemaView;
        }
    }

    private static void resolveStatement(ValNode node, Env env, TypeContext context) {
        if (node instanceof ValNode.Assignment assignment) {
            resolveStatement(assignment.value(), env, context);
            env.put(assignment.name(), new Binding.Unknown());
        } else if (node instanceof ValNode.Block block) {
            resolveBody(block.stmts(), new Env(env), context);
        } else if (node instanceof ValNode.ArrowFunc arrow) {
            Env local = new Env(env);
            for (String name : arrow.params()) local.put(name, new Binding.Unknown());
            resolveBody(arrow.body(), local, context);
        } else if (node instanceof ValNode.FuncDecl function) {
            Env local = new Env(env);
            if (!function.name().isEmpty()) local.put(function.name(), new Binding.Unknown());
            for (String name : function.params()) local.put(name, new Binding.Unknown());
            resolveBody(function.body(), local, context);
        } else if (node instanceof ValNode.ObjectMethod method) {
            Env local = new Env(env);
            for (String name : method.params()) local.put(name, new Binding.Unknown());
            resolveBody(method.body().stmts(), local, context);
        } else if (node != null) {
            resolveExpr(node, env, context);
            node.forEachChild(child -> resolveStatement(child, env, context));
        }
    }

    /// Resolves the type of an expression and reports accesses to unknown members.
    private static ResolvedValue resolveExpr(ValNode node, Env env, TypeContext context) {
        if (node instanceof ValNode.Identifier id) {
            return env.lookup(id.name()) instanceof Binding.Input input ? input.value() : new ResolvedValue.Unknown();
        }
        if (node instanceof ValNode.MemberAccess access) {
            ResolvedValue obj = resolveExpr(access.object(), env, context);
            return resolveMemberAccess(obj, access.member(), access.start(), access.bracket(), context);
        }
        if (node instanceof ValNode.ComputedMemberAccess computed) {
            String key = resolveStringKey(computed.key(), env);
            if (key == null) {
                // Dynamic key at runtime: nothing can be proven statically, so nothing is reported
                return new ResolvedValue.Unknown();
            }
            ResolvedValue obj = resolveExpr(computed.object(), env, context);
            return resolveMemberAccess(obj, key, computed.start(), true, context);
        }
        if (node instanceof ValNode.CallExpr call) {
            if (call.callee() instanceof ValNode.MemberAccess access) {
                ResolvedValue obj = resolveExpr(access.object(), env, context);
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
                ResolvedValue obj = resolveExpr(computed.object(), env, context);
                if (obj instanceof ResolvedValue.Unknown) {
                    return new ResolvedValue.Unknown();
                }
                return resolveCall(obj, key, call.args().size(), computed.start(), context);
            }
            return new ResolvedValue.Unknown();
        }
        return new ResolvedValue.Unknown();
    }

    private static ResolvedValue rootValue(TypeContext context) {
        // Reflection cannot enumerate a ProxyObject's dynamic members.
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
        // An unknown parameter type is not a known type with no members.
        if (classes.isEmpty() && apiMembers.isEmpty()) {
            return new ResolvedValue.Unknown();
        }
        if (!classes.isEmpty() && apiMembers.isEmpty()) {
            return new ResolvedValue.JavaTypes(classes);
        }
        if (classes.isEmpty()) {
            return new ResolvedValue.ApiMembers(apiMembers);
        }
        // When both sources contribute, check root member names without inferring nested types.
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
                if (GuestMembers.stringMember(c, member)) return new ResolvedValue.Unknown();
                JavaMemberIndex.ExposedMembers exposed = JavaMemberIndex.exposedMembersOf(c);
                if (exposed.hasMember(member)) {
                    anyKnown = true;
                    for (Type type : exposed.propertyTypes(member)) {
                        nextClasses.addAll(JavaMemberIndex.typeClasses(type));
                    }
                }
            }
            if (!anyKnown) {
                if (classes.stream().anyMatch(Map.class::isAssignableFrom)) return new ResolvedValue.Unknown();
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
                if (GuestMembers.stringMember(c, member)) return new ResolvedValue.Unknown();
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
            Set<Class<?>> result = new LinkedHashSet<>(nextClasses);
            return GuestMembers.dynamic(result) ? new ResolvedValue.Unknown() : new ResolvedValue.JavaTypes(result);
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
