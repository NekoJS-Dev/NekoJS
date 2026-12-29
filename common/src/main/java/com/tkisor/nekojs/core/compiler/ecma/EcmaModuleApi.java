package com.tkisor.nekojs.core.compiler.ecma;

import com.tkisor.nekojs.api.module.ModuleApi;
import com.tkisor.nekojs.api.module.ModuleNames;
import com.tkisor.nekojs.api.module.ModuleType;
import com.tkisor.nekojs.core.compiler.ecma.EcmaScanner.Token;
import com.tkisor.nekojs.core.types.TypeRef;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.tkisor.nekojs.api.module.ModuleType.Primitive.BOOLEAN;
import static com.tkisor.nekojs.api.module.ModuleType.Primitive.NULL;
import static com.tkisor.nekojs.api.module.ModuleType.Primitive.NUMBER;
import static com.tkisor.nekojs.api.module.ModuleType.Primitive.STRING;
import static com.tkisor.nekojs.api.module.ModuleType.Primitive.UNDEFINED;
import static com.tkisor.nekojs.api.module.ModuleType.Primitive.UNKNOWN;
import static com.tkisor.nekojs.core.compiler.ecma.Syntax.*;

/// Captures module-scope declarations as the ordinary parser consumes them. Resolution is
/// delayed until the last statement so an export may refer to a later declaration, and a
/// lexical binding named `module` or `exports` cannot be mistaken for a CommonJS global.
final class EcmaModuleApi {
    private record Binding(Value value, String documentation) {}
    private record Alias(Scope scope, String local, String exported) {}
    private record Import(String specifier, String name) {}
    private record Write(Scope scope, Reference receiver, String property, Binding binding) {}

    private final EcmaScanner scanner;
    private final EcmaModuleTypes types = new EcmaModuleTypes();
    private final Map<Scope.Symbol, Binding> bindings = new IdentityHashMap<>();
    private final Map<Scope.Symbol, List<Value>> overloads = new IdentityHashMap<>();
    private final Map<Scope.Symbol, ModuleType> resolved = new IdentityHashMap<>();
    private final Map<String, Binding> exports = new LinkedHashMap<>();
    private final List<Alias> aliases = new ArrayList<>();
    private final Map<Scope.Symbol, Import> imports = new IdentityHashMap<>();
    private final List<ModuleApi.Reexport> reexports = new ArrayList<>();
    private final List<ModuleApi.AuthoredType> augmentations = new ArrayList<>();
    final Set<String> ambientReferences = new LinkedHashSet<>();
    private final List<Write> writes = new ArrayList<>();
    private final Set<Scope> invoked = new HashSet<>();
    private int depth;

    EcmaModuleApi(EcmaScanner scanner) {
        this.scanner = scanner;
        scanner.retainDocumentation();
    }

    private Binding binding(Scope owner, Value expression, int start) {
        var doc = EcmaDocumentation.read(scanner.documentation(start));
        return new Binding(doc.enrich(expression, start, owner), doc.text());
    }

    Property property(Scope owner, String name, int start, Value expression) {
        return new Property(name, binding(owner, expression, start).value());
    }

    void value(Scope owner, Token name, Value expression, int start, boolean overload, boolean publish, boolean asDefault) {
        var binding = binding(owner, expression, start);
        if (name != null) {
            var symbol = owner.bind(name.text());
            bindings.put(symbol, binding);
            if (overload) overloads.computeIfAbsent(symbol, ignored -> new ArrayList<>()).add(binding.value());
        }
        if (publish) {
            var reference = name == null ? binding : new Binding(new Reference(name.start(), owner, name.text()), "");
            exports.put(asDefault ? "default" : name.text(), reference);
        }
    }

    void type(Scope scope, Token name, int start, int end, boolean publish) {
        var doc = EcmaDocumentation.read(scanner.documentation(start));
        types.declaration(scope, name.text(), doc.text(), publish ? scanner.text.substring(start, end) : null);
    }

    void enumeration(Scope scope, Token name, Map<String, Object> constants, int start, boolean publish) {
        var fields = new ArrayList<TypeRef.Field>();
        constants.forEach((key, value) -> fields.add(new TypeRef.Field(start, key,
                new TypeRef.Literal(start, value), false, true)));
        value(scope, name, new Typed(start, scope, new TypeRef.Shape(start, fields)), start, false, publish, false);
        if (publish) types.request(name.text(), scope.type(name.text()));
    }

    void augmentation(int start, int end) {
        augmentations.add(new ModuleApi.AuthoredType("typescript", scanner.text.substring(start, end)));
    }

    void typeImport(String specifier, String imported, String local) {
        if (!imported.equals("*") && ModuleNames.isSpecifier(specifier)) {
            types.imports.put(local, new ModuleApi.TypeImport(specifier, imported, local));
        }
    }

    void imported(Scope.Symbol local, String specifier, String name) {
        imports.put(local, new Import(specifier, name));
    }

    void reexport(String specifier, String imported, String exported, boolean typeOnly) {
        reexports.add(new ModuleApi.Reexport(specifier, imported, exported, typeOnly));
    }

    void alias(Scope scope, Token local, String exported, boolean typeOnly) {
        if (exported == null || exported.isBlank()) return;
        if (typeOnly) aliases.add(new Alias(scope, local.text(), exported));
        else exports.put(exported, new Binding(new Reference(local.start(), scope, local.text()), ""));
    }

    Value invocation(int at, Value target, List<Value> arguments) {
        if (target instanceof Typed fn && fn.type() instanceof TypeRef.Callable) invoked.add(fn.scope());
        if (target instanceof Member m && m.receiver().name().equals("Object") && m.name().equals("freeze")
                && arguments.size() == 1 && m.receiver().scope().resolve("Object") == null) return arguments.getFirst();
        return new Invocation(at, target);
    }

    void assignment(Scope scope, Value target, Value value) {
        if (target instanceof Member m) {
            var receiver = m.receiver();
            if (receiver.name().equals("module") && m.name().equals("exports")) {
                writes.add(new Write(scope, receiver, null, binding(scope, value, target.at())));
            } else if (receiver.name().equals("exports")) {
                writes.add(new Write(scope, receiver, m.name(), binding(scope, value, target.at())));
            }
        } else if (target instanceof ExportProperty member) {
            writes.add(new Write(scope, member.receiver(), member.name(), binding(scope, value, target.at())));
        }
    }

    private boolean active(Write write) {
        var receiver = write.receiver();
        if (receiver.scope().resolve(receiver.name()) != null) return false;
        for (Scope scope = write.scope().functionScope(); scope.parent != null; scope = scope.parent.functionScope()) {
            if (!invoked.contains(scope)) return false;
        }
        return true;
    }

    ModuleApi finish(Scope root) {
        for (var alias : aliases) {
            var source = types.imports.get(alias.local());
            if (source != null) reexport(source.specifier(), source.imported(), alias.exported(), true);
            else types.request(alias.exported(), alias.scope().type(alias.local()));
        }
        var values = new LinkedHashMap<String, ModuleApi.Value>();
        exports.forEach((name, binding) -> {
            if (binding.value() instanceof Reference ref) {
                var imported = imports.get(ref.scope().resolve(ref.name()));
                if (imported != null) {
                    reexport(imported.specifier(), imported.name(), name, false);
                    return;
                }
            }
            values.put(name, exported(name, binding));
        });
        applyCommonJs(values);
        for (String name : ambientReferences) {
            if (!types.imports.containsKey(name)) types.request(name, root.type(name));
        }
        return ModuleApi.inferred(List.copyOf(values.values()), types.finish(), reexports, types.imports,
                augmentations, ambientReferences);
    }

    private void applyCommonJs(Map<String, ModuleApi.Value> values) {
        ModuleApi.Value root = null;
        boolean hasWrites = false;
        for (var write : writes) {
            if (!active(write)) continue;
            hasWrites = true;
            if (write.property() == null) {
                values.clear();
                root = exported("default", write.binding());
                for (var field : types.members(root.type())) {
                    values.put(field.name(), new ModuleApi.Value(field.name(), field.type()));
                }
            } else if (!write.property().isBlank() && (root == null || !write.receiver().name().equals("exports"))) {
                values.put(write.property(), exported(write.property(), write.binding()));
            }
        }
        if (!hasWrites) return;
        if (root != null && !(root.type() instanceof ModuleType.Shape)) {
            values.put("default", root);
        } else if (values.containsKey("default")) {
            // A CommonJS property called "default" is a field on the ESM default, never its replacement.
            var members = values.values().stream().map(value -> new ModuleType.Member(value.name(), value.type())).toList();
            values.put("default", new ModuleApi.Value("default", new ModuleType.Shape(members)));
        }
    }

    private ModuleApi.Value exported(String name, Binding binding) {
        if (binding.value() instanceof Reference ref && binding.documentation().isEmpty()) {
            var local = bindings.get(ref.scope().resolve(ref.name()));
            if (local != null) binding = new Binding(ref, local.documentation());
        }
        return new ModuleApi.Value(name, typeOf(binding.value()), binding.documentation());
    }

    private ModuleType typeOf(Value value) {
        if (value == null || depth >= 64) return UNKNOWN;
        depth++;
        try {
            return switch (value) {
                case Reference ref -> reference(ref);
                case Typed t -> types.project(result(t.type(), t.directReturn()), t.scope());
                case Constructed cls -> types.constructor(cls);
                case Scalar scalar -> primitive(scalar);
                case Fields object -> shape(object);
                case Elements list -> new ModuleType.Array(elementType(list.items()));
                case Member member -> types.members(typeOf(member.receiver())).stream()
                        .filter(m -> m.name().equals(member.name())).findFirst().map(ModuleType.Member::type).orElse(UNKNOWN);
                case Invocation call -> {
                    var type = typeOf(call.target());
                    yield type instanceof ModuleType.Function f && f.signatures().size() == 1
                            ? f.signatures().getFirst().returns() : UNKNOWN;
                }
                default -> UNKNOWN;
            };
        } finally { depth--; }
    }

    private ModuleType elementType(List<Value> items) {
        if (items.isEmpty()) return UNKNOWN;
        var first = typeOf(items.getFirst());
        for (int index = 1; index < items.size(); index++) {
            var next = typeOf(items.get(index));
            if (first != next && !first.equals(next)) return UNKNOWN;
        }
        return first;
    }

    static TypeRef result(TypeRef declared, Value returned) {
        if (returned instanceof Scalar literal) {
            if (declared == null) return inferred(literal, literal.at());
            if (declared instanceof TypeRef.Callable fn && fn.returns() == null) {
                return new TypeRef.Callable(fn.at(), fn.typeParameters(), fn.parameters(), inferred(literal, literal.at()));
            }
        }
        return declared;
    }

    private ModuleType reference(Reference ref) {
        var symbol = ref.scope().resolve(ref.name());
        if (symbol == null) return ref.name().equals("undefined") ? UNDEFINED : UNKNOWN;
        if (symbol.annotation != null) return types.project(symbol.annotation, symbol.owner);
        var binding = bindings.get(symbol);
        if (binding == null) return UNKNOWN;
        // An initializer can reference its own binding through a closure or object member.
        var existing = resolved.putIfAbsent(symbol, UNKNOWN);
        if (existing != null) return existing;
        ModuleType result;
        if (overloads.containsKey(symbol)) {
            var calls = new ArrayList<ModuleType.Signature>();
            for (var overload : overloads.get(symbol)) {
                if (typeOf(overload) instanceof ModuleType.Function f) calls.addAll(f.signatures());
            }
            result = calls.isEmpty() ? UNKNOWN : new ModuleType.Function(calls);
        } else {
            result = typeOf(binding.value());
        }
        resolved.put(symbol, result);
        return result;
    }

    private ModuleType.Shape shape(Fields fields) {
        var members = new LinkedHashMap<String, ModuleType.Member>();
        for (var entry : fields.entries()) {
            var type = typeOf(entry.value());
            if (entry.name() == null) {
                for (var member : types.members(type)) members.put(member.name(), member);
            } else if (!entry.name().isBlank()) {
                members.put(entry.name(), new ModuleType.Member(entry.name(), type));
            }
        }
        return new ModuleType.Shape(List.copyOf(members.values()));
    }

    private static ModuleType primitive(Scalar value) {
        return switch (value.value()) {
            case null -> NULL;
            case Number ignored -> NUMBER;
            case Boolean ignored -> BOOLEAN;
            case String ignored -> STRING;
            default -> UNKNOWN;
        };
    }

    static TypeRef inferred(Value value, int start) {
        if (value instanceof Typed typed) return typed.type();
        if (value instanceof Scalar scalar) {
            return switch (scalar.value()) {
                case null -> new TypeRef.Literal(start, null);
                case Number ignored -> new TypeRef.Named(start, "number", List.of());
                case Boolean ignored -> new TypeRef.Named(start, "boolean", List.of());
                case String ignored -> new TypeRef.Named(start, "string", List.of());
                default -> new TypeRef.Opaque(start);
            };
        }
        return new TypeRef.Opaque(start);
    }

    static final class ClassDescription {
        private final List<TypeRef.Callable> constructors = new ArrayList<>();
        private final List<TypeRef.Field> members = new ArrayList<>();
        private final Set<String> overloads = new HashSet<>();

        void constructor(EcmaParser.ParsedMethod method) {
            if (method.overload() || constructors.isEmpty()) constructors.add(method.signature());
            members.addAll(method.fields());
        }

        void field(TypeRef.Field field, boolean overload) {
            String key = (field.isStatic() ? "+" : "-") + field.name();
            if (overload) overloads.add(key);
            if (overload || !overloads.contains(key)) members.add(field);
        }

        Constructed finish(int at, Scope scope, String name, List<String> parameters) {
            scope.bindType(name, parameters, new TypeRef.Shape(at, members));
            return new Constructed(at, scope, name, constructors);
        }
    }
}
