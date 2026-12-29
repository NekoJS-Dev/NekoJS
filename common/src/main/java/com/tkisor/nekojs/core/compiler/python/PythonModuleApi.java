package com.tkisor.nekojs.core.compiler.python;

import com.tkisor.nekojs.api.compiler.NekoCompileException;
import com.tkisor.nekojs.api.module.ModuleApi;
import com.tkisor.nekojs.api.module.ModuleType;
import com.tkisor.nekojs.api.module.ModuleType.*;
import com.tkisor.nekojs.core.compiler.python.ast.PythonNode;
import com.tkisor.nekojs.core.compiler.python.ast.PythonNode.*;
import com.tkisor.nekojs.core.compiler.source.SourceText;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.tkisor.nekojs.api.module.ModuleType.Primitive.*;

/// Reads only declarations that the Python binder exports. Annotations and docstrings are
/// syntax data. Neither annotation expressions nor default values are executed.
final class PythonModuleApi {
    private final Map<String, ModuleApi.TypeImport> imports = new LinkedHashMap<>();
    private final Set<String> classes = new HashSet<>();
    private final Set<String> typingNamespaces = new HashSet<>(Set.of("typing"));
    private final Map<String, String> typingNames = new LinkedHashMap<>();
    private final Set<String> typeNames = new HashSet<>();
    private Set<String> activeParameters = Set.of();
    private final Map<String, ModuleApi.Value> values = new LinkedHashMap<>();
    private final Map<String, ModuleApi.Definition> types = new LinkedHashMap<>();

    private PythonModuleApi() {}

    static ModuleApi describe(PythonModuleBindings bindings) {
        var api = new PythonModuleApi();
        var body = bindings.module.body();
        for (var stmt : body) {
            if (stmt instanceof ClassDef cls && cls.decorators().isEmpty()) api.classes.add(cls.name());
            if (stmt instanceof TypeAlias alias) api.typeNames.add(alias.name());
            if (stmt instanceof Import imp) {
                for (var spec : imp.specs()) {
                    if ("typing".equals(spec.name()) && spec.alias() != null) api.typingNamespaces.add(spec.alias());
                }
            }
            if (stmt instanceof ImportFrom from) {
                // Module descriptions precede catalog construction. Recognize standard
                // annotation imports without loading the module or executing its code.
                var target = from.module().equals("typing") ? java.util.Optional.of("python:typing")
                        : bindings.specifier(from.module());
                target.ifPresent(id -> {
                    for (var spec : from.specs()) {
                        String local = spec.alias() == null ? spec.name() : spec.alias();
                        if (id.equals("python:typing")) api.typingNames.put(local, spec.name());
                        else api.imports.put(local, new ModuleApi.TypeImport(id, spec.name(), local));
                    }
                });
            }
        }
        for (var stmt : body) api.statement(stmt);
        var exported = bindings.exports().stream()
                .map(name -> api.values.getOrDefault(name, new ModuleApi.Value(name, UNKNOWN))).toList();
        return ModuleApi.inferred(exported, List.copyOf(api.types.values()), List.of(), api.imports);
    }

    private void statement(PythonNode stmt) {
        if (stmt instanceof TypeAlias alias) {
            activeParameters = Set.copyOf(alias.typeParameters());
            types.put(alias.name(), new ModuleApi.Definition(alias.name(), alias.typeParameters(), annotation(alias.value()), ""));
            activeParameters = Set.of();
        } else if (stmt instanceof FunctionDef def) {
            ModuleType type = def.decorators().isEmpty() ? new Function(signature(def, false)) : UNKNOWN;
            values.put(def.name(), new ModuleApi.Value(def.name(), type, doc(def.body())));
        } else if (stmt instanceof Assign assign) {
            for (var target : assign.targets()) {
                if (target instanceof Name name) {
                    values.put(name.id(), new ModuleApi.Value(name.id(), assignedType(assign)));
                }
            }
        } else if (stmt instanceof ClassDef cls && cls.decorators().isEmpty()) {
            activeParameters = Set.copyOf(cls.typeParameters());
            describeClass(cls);
            activeParameters = Set.of();
        }
    }

    private static String doc(List<PythonNode> body) {
        return !body.isEmpty() && body.getFirst() instanceof ExprStmt expr && expr.expr() instanceof StrLit text
                ? text.value().strip() : "";
    }

    private ModuleType assignedType(Assign assign) {
        if (assign.annotation() != null) return annotation(assign.annotation());
        if (assign.value() instanceof Name ref && values.containsKey(ref.id())) return values.get(ref.id()).type();
        return literalType(assign.value());
    }

    private static ModuleType literalType(PythonNode expr) {
        return switch (expr) {
            case StrLit ignored -> STRING;
            case BoolLit ignored -> BOOLEAN;
            case IntLit ignored -> INT;
            case FloatLit ignored -> NUMBER;
            case NoneLit ignored -> NULL;
            case ListLit list -> {
                var elements = list.elements().stream().map(PythonModuleApi::literalType).distinct().toList();
                yield new Array(elements.size() == 1 ? elements.getFirst() : UNKNOWN);
            }
            case TupleLit tuple -> new Tuple(tuple.elements().stream().map(PythonModuleApi::literalType).toList());
            default -> UNKNOWN;
        };
    }

    private Signature signature(FunctionDef def, boolean receiver) {
        var outer = activeParameters;
        activeParameters = new HashSet<>(outer);
        activeParameters.addAll(def.typeParameters());
        var parameters = new ArrayList<Parameter>();
        for (int index = receiver ? 1 : 0; index < def.params().size(); index++) {
            Param p = def.params().get(index);
            // Keyword carriers are private to the lowered implementation. Imported calls are positional.
            if (!p.kwDict() && !p.keywordOnly()) {
                parameters.add(new Parameter(p.name(), annotation(p.annotation()), p.defaultValue() != null, p.starArg()));
            }
        }
        ModuleType returns = annotation(def.returns());
        if (def.returns() == null && !def.isGenerator() && def.body().size() == 1
                && def.body().getFirst() instanceof Return direct && direct.value() != null) {
            returns = literalType(direct.value());
        }
        if (def.async()) returns = new Named(def.isGenerator() ? "AsyncIterable" : "Promise", List.of(returns));
        activeParameters = outer;
        return new Signature(def.typeParameters(), parameters, returns);
    }

    private void describeClass(ClassDef cls) {
        var instance = new Named(cls.name(), cls.typeParameters().stream().<ModuleType>map(Named::new).toList());
        var members = new LinkedHashMap<String, Member>();
        var constructor = new Signature(List.of(), instance);
        var base = !cls.bases().isEmpty() && cls.bases().getFirst() instanceof Name name ? values.get(name.id()) : null;
        if (base != null && base.type() instanceof Constructor parent) {
            var definition = types.get(parent.instance().name());
            if (definition != null && definition.type() instanceof Shape inherited) {
                inherited.members().forEach(member -> members.put(member.name(), member));
            }
            constructor = new Signature(parent.signatures().getFirst().parameters(), instance);
        }
        for (var stmt : cls.body()) {
            if (stmt instanceof Assign assign && assign.targets().getFirst() instanceof Name field) {
                members.put(field.id(), new Member(field.id(), assignedType(assign)));
            }
            if (!(stmt instanceof FunctionDef def)) continue;
            boolean isStatic = def.decorated("staticmethod");
            boolean isClass = def.decorated("classmethod");
            boolean property = def.decorated("property");
            var method = signature(def, !isStatic);
            if (def.name().equals("__init__")) {
                constructor = new Signature(method.parameters(), instance);
                instanceFields(def, method.parameters(), members);
            } else {
                String name = def.name();
                ModuleType type = property ? method.returns() : new Function(method);
                members.put(name, new Member(name, type, false, property, isStatic || isClass));
            }
        }
        var shape = new Shape(List.copyOf(members.values()));
        String documentation = doc(cls.body());
        types.put(cls.name(), new ModuleApi.Definition(cls.name(), cls.typeParameters(), shape, documentation));
        values.put(cls.name(), new ModuleApi.Value(cls.name(), new Constructor(instance, List.of(constructor)), documentation));
    }

    private void instanceFields(FunctionDef init, List<Parameter> params, Map<String, Member> members) {
        if (init.params().isEmpty()) return;
        String receiver = init.params().getFirst().name();
        for (var stmt : init.body()) {
            if (!(stmt instanceof Assign a) || !(a.targets().getFirst() instanceof Attribute attr)
                    || !(attr.obj() instanceof Name self) || !self.id().equals(receiver)) continue;
            ModuleType type = a.annotation() != null ? annotation(a.annotation())
                    : a.value() instanceof Name value ? params.stream().filter(p -> p.name().equals(value.id()))
                    .findFirst().map(Parameter::type).orElse(UNKNOWN) : literalType(a.value());
            members.put(attr.attr(), new Member(attr.attr(), type));
        }
    }

    private ModuleType annotation(PythonNode expr) {
        return annotation(expr, 0);
    }

    private ModuleType annotation(PythonNode expr, int depth) {
        if (expr == null || depth >= 64) return UNKNOWN;
        if (expr instanceof NoneLit) return NULL;
        if (expr instanceof StrLit forward) {
            var source = new SourceText(null, forward.value().strip(), true);
            try {
                var parser = new PythonParser(new PythonLexer(source).tokenize(), new PythonOrigins(source));
                return annotation(parser.parseForwardAnnotation(), depth + 1);
            } catch (NekoCompileException ignored) {
                // Quoted hints are optional. Unsupported syntax must not reject the module.
                return UNKNOWN;
            }
        }
        if (expr instanceof Binary bin && bin.op().equals("|")) {
            return new Union(List.of(annotation(bin.left(), depth + 1), annotation(bin.right(), depth + 1)));
        }
        var base = expr instanceof Index index ? index.obj() : expr;
        String name = switch (base) {
            case Name ref -> typingNames.getOrDefault(ref.id(), ref.id());
            case Attribute attr when attr.obj() instanceof Name ref && typingNamespaces.contains(ref.id()) -> attr.attr();
            default -> "";
        };
        List<PythonNode> args = expr instanceof Index index
                ? index.index() instanceof TupleLit tuple ? tuple.elements() : List.of(index.index())
                : List.of();
        if (name.equals("Literal")) {
            var literals = args.stream().map(PythonModuleApi::literal).toList();
            return literals.isEmpty() ? UNKNOWN : literals.size() == 1 ? literals.getFirst() : new Union(literals);
        }
        var arguments = args.stream().map(arg -> annotation(arg, depth + 1)).toList();
        if (classes.contains(name) || imports.containsKey(name) || activeParameters.contains(name) || typeNames.contains(name)) return new Named(name, arguments);
        var item = arguments.size() == 1 ? arguments.getFirst() : UNKNOWN;
        return switch (name) {
            case "str" -> STRING;
            case "bool" -> BOOLEAN;
            case "int" -> INT;
            case "float" -> NUMBER;
            case "None" -> NULL;
            case "object" -> OBJECT;
            case "Any" -> ANY;
            case "Never", "NoReturn" -> NEVER;
            case "list", "List", "Sequence" -> new Array(item);
            case "Iterable" -> new Named("Iterable", List.of(item));
            case "Final", "ClassVar" -> item;
            case "Annotated" -> arguments.isEmpty() ? UNKNOWN : arguments.getFirst();
            case "tuple", "Tuple" -> arguments.isEmpty() ? new Array(UNKNOWN) : new Tuple(arguments);
            case "set", "Set" -> new Named("Set", List.of(item));
            case "dict", "Dict", "Mapping" -> new Named("Record", arguments.size() == 2 ? arguments : List.of(STRING, UNKNOWN));
            case "Optional" -> new Union(List.of(item, NULL));
            case "Union" -> arguments.isEmpty() ? UNKNOWN : new Union(arguments);
            case "Iterator" -> new Named("Iterator", List.of(item));
            case "Callable" -> {
                if (args.size() != 2 || !(args.getFirst() instanceof ListLit params)) yield UNKNOWN;
                var parameters = new ArrayList<Parameter>();
                for (var p : params.elements()) {
                    parameters.add(new Parameter("arg" + parameters.size(), annotation(p, depth + 1), false, false));
                }
                yield new Function(new Signature(parameters, arguments.getLast()));
            }
            default -> UNKNOWN;
        };
    }

    private static ModuleType literal(PythonNode value) {
        return switch (value) {
            case NoneLit ignored -> NULL;
            case StrLit text -> new Literal(text.value());
            case BoolLit flag -> new Literal(flag.value());
            case IntLit number -> new Literal(number.value());
            default -> UNKNOWN;
        };
    }
}
