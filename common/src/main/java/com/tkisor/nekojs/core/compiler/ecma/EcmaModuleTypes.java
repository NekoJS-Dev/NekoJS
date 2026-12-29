package com.tkisor.nekojs.core.compiler.ecma;

import com.tkisor.nekojs.api.module.ModuleApi;
import com.tkisor.nekojs.api.module.ModuleType;
import com.tkisor.nekojs.core.types.TypeRef;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.tkisor.nekojs.api.module.ModuleType.Primitive.*;

/// Project authored types into the portable module API. The work queue follows each named
/// definition once, so even mutually recursive definitions remain finite.
final class EcmaModuleTypes {
    private static final Set<String> LIBRARY_TYPES = Set.of(
            "Record", "Partial", "Required", "Readonly", "Pick", "Omit", "Exclude", "Extract",
            "NonNullable", "ReturnType", "Parameters", "Promise", "PromiseLike", "Awaited",
            "Map", "ReadonlyMap", "Set", "ReadonlySet", "WeakMap", "WeakSet", "Date", "RegExp", "Error",
            "ArrayBuffer", "Uint8Array", "Int8Array", "Uint16Array", "Int16Array", "Uint32Array",
            "Int32Array", "Float32Array", "Float64Array", "BigUint64Array", "BigInt64Array", "DataView",
            "Iterator", "Iterable", "IterableIterator", "AsyncIterator", "AsyncIterable", "Generator");

    private record Declaration(String name, Scope.TypeBinding binding) {}
    private record Source(String name, String documentation, ModuleApi.AuthoredType authored) {}
    private record Context(Scope scope, Set<String> variables, ModuleType.Named self) {
        Context enter(List<String> params) {
            if (params.isEmpty()) return this;
            var all = new HashSet<>(variables);
            all.addAll(params);
            return new Context(scope, all, self);
        }
    }

    final Map<String, ModuleApi.TypeImport> imports = new LinkedHashMap<>();
    private final Map<Scope.TypeBinding, Source> sources = new IdentityHashMap<>();
    private final ArrayDeque<Declaration> pending = new ArrayDeque<>();
    private final LocalTypes localTypes = new LocalTypes();
    private final Set<String> added = new HashSet<>();
    private final Map<String, ModuleApi.Definition> definitions = new LinkedHashMap<>();
    private int projectionDepth;

    void declaration(Scope scope, String name, String documentation, String source) {
        var binding = scope.type(name);
        if (binding == null) return;
        var authored = source == null ? null : new ModuleApi.AuthoredType("typescript", source);
        sources.put(binding, new Source(name, documentation, authored));
        if (source != null) request(name, binding);
    }

    void request(String name, Scope.TypeBinding binding) {
        if (binding != null && added.add(name)) pending.addLast(new Declaration(name, binding));
    }

    private void resolve() {
        while (!pending.isEmpty()) {
            var declaration = pending.removeFirst();
            var binding = declaration.binding();
            var info = sources.get(binding);
            var parameters = binding.parameters().stream().<ModuleType>map(ModuleType.Named::new).toList();
            if (info != null && info.authored() != null && !info.name().equals(declaration.name())) {
                // A renamed export refers to the authored declaration. Replaying it would
                // declare the original name twice while leaving the public alias undefined.
                definitions.put(declaration.name(), new ModuleApi.Definition(declaration.name(), binding.parameters(),
                        new ModuleType.Named(info.name(), parameters), info.documentation()));
                continue;
            }
            var self = new ModuleType.Named(declaration.name(), parameters);
            var context = new Context(binding.owner(), Set.copyOf(binding.parameters()), self);
            var type = project(binding.type(), context);
            definitions.put(declaration.name(), new ModuleApi.Definition(declaration.name(), binding.parameters(), type,
                    info == null ? "" : info.documentation(), info == null ? null : info.authored()));
        }
    }

    List<ModuleApi.Definition> finish() {
        resolve();
        return List.copyOf(definitions.values());
    }

    ModuleType project(TypeRef ref, Scope scope) {
        return project(ref, new Context(scope, Set.of(), null));
    }

    private ModuleType project(TypeRef ref, Context ctx) {
        // Postfix array dimensions can compound the parser's expression nesting limit.
        if (projectionDepth >= 128) return UNKNOWN;
        projectionDepth++;
        try {
            return projectValue(ref, ctx);
        } finally {
            projectionDepth--;
        }
    }

    private ModuleType projectValue(TypeRef ref, Context ctx) {
        return switch (ref) {
            case null -> UNKNOWN;
            case TypeRef.Opaque ignored -> UNKNOWN;
            case TypeRef.Literal value -> literal(value.value());
            case TypeRef.Named named -> named(named, ctx);
            case TypeRef.Array array -> new ModuleType.Array(project(array.element(), ctx));
            case TypeRef.Template template -> project(localTypes.resolve(new LocalTypes.Use(ctx.scope(), template)).type(), ctx);
            case TypeRef.Tuple tuple -> new ModuleType.Tuple(project(tuple.items(), ctx), tuple.required(),
                    tuple.rest() == null ? null : project(tuple.rest(), ctx));
            case TypeRef.Union union -> new ModuleType.Union(project(union.choices(), ctx));
            case TypeRef.Intersection and -> new ModuleType.Intersection(project(and.parts(), ctx));
            case TypeRef.Enumeration e -> new ModuleType.Union(e.values().stream().map(EcmaModuleTypes::literal).toList());
            case TypeRef.Shape shape -> shape(shape, ctx);
            case TypeRef.Callable callable -> new ModuleType.Function(signature(callable, ctx));
        };
    }

    static ModuleType literal(Object value) {
        if (value == null) return NULL;
        if (value instanceof Double number && !Double.isFinite(number)) return NUMBER;
        return new ModuleType.Literal(value);
    }

    private List<ModuleType> project(List<TypeRef> refs, Context ctx) {
        return refs.stream().map(type -> project(type, ctx)).toList();
    }

    private ModuleType named(TypeRef.Named ref, Context ctx) {
        String name = switch (ref.name()) {
            case "#index" -> "Record";
            case "#Partial", "#Required", "#Readonly" -> ref.name().substring(1);
            default -> ref.name();
        };
        var args = project(ref.arguments(), ctx);
        if (ctx.self() != null && name.equals("this")) return ctx.self();
        if (ctx.variables().contains(name) || added.contains(name)) return new ModuleType.Named(name, args);
        Scope.TypeBinding binding = ctx.scope().type(name);
        if (binding != null && (!(binding.type() instanceof TypeRef.Opaque) || sources.containsKey(binding))) {
            request(name, binding);
            return new ModuleType.Named(name, args);
        }
        if (imports.containsKey(name)) return new ModuleType.Named(name, args);
        return switch (name) {
            case "string" -> STRING;
            case "boolean" -> BOOLEAN;
            case "number" -> NUMBER;
            case "bigint" -> BIGINT;
            case "object" -> OBJECT;
            case "symbol" -> SYMBOL;
            case "void" -> VOID;
            case "never" -> NEVER;
            case "undefined" -> UNDEFINED;
            case "any" -> ANY;
            case "Array", "ReadonlyArray" -> new ModuleType.Array(args.size() == 1 ? args.getFirst() : UNKNOWN);
            default -> LIBRARY_TYPES.contains(name) ? new ModuleType.Named(name, args) : UNKNOWN;
        };
    }

    private ModuleType.Shape shape(TypeRef.Shape shape, Context ctx) {
        var members = new LinkedHashMap<String, ModuleType.Member>();
        for (var field : shape.fields()) {
            if (field.name() == null || field.name().isBlank()) continue;
            var type = project(field.type(), ctx);
            var key = (field.isStatic() ? "+" : "-") + field.name();
            var previous = members.get(key);
            if (previous != null && previous.type() instanceof ModuleType.Function first
                    && type instanceof ModuleType.Function next) {
                var overloads = new ArrayList<>(first.signatures());
                overloads.addAll(next.signatures());
                type = new ModuleType.Function(overloads);
            }
            members.put(key, new ModuleType.Member(field.name(), type, field.optional(), field.readonly(), field.isStatic()));
        }
        var calls = shape.calls().stream().map(call -> signature(call, ctx)).toList();
        var constructors = shape.constructors().stream().map(call -> signature(call, ctx)).toList();
        return new ModuleType.Shape(List.copyOf(members.values()), calls, constructors);
    }

    private ModuleType.Signature signature(TypeRef.Callable callable, Context ctx) {
        Context scope = ctx.enter(callable.typeParameters());
        var params = new ArrayList<ModuleType.Parameter>();
        for (var param : callable.parameters()) {
            ModuleType type = project(param.type(), scope);
            if (param.variadic() && type instanceof ModuleType.Array array) type = array.element();
            params.add(new ModuleType.Parameter(param.name(), type, param.optional(), param.variadic()));
        }
        return new ModuleType.Signature(callable.typeParameters(), params, project(callable.returns(), scope));
    }

    ModuleType.Constructor constructor(Syntax.Constructed cls) {
        var binding = cls.owner().type(cls.name());
        request(cls.name(), binding);
        var instance = new ModuleType.Named(cls.name());
        var scope = new Context(cls.owner(), binding == null ? Set.of() : Set.copyOf(binding.parameters()), instance);
        var signatures = new ArrayList<ModuleType.Signature>();
        for (var ctor : cls.constructors()) {
            var signature = signature(ctor, scope);
            signatures.add(new ModuleType.Signature(signature.typeParameters(), signature.parameters(), instance));
        }
        if (signatures.isEmpty()) signatures.add(new ModuleType.Signature(List.of(), instance));
        return new ModuleType.Constructor(instance, signatures);
    }

    /// Static properties of object-valued exports include the members of their base interfaces.
    /// Keep property types as named references. Only the outer object is opened for CommonJS.
    List<ModuleType.Member> members(ModuleType type) {
        resolve();
        return ModuleApi.members(type, definitions);
    }
}
