package com.tkisor.nekojs.probe.backend.typescript;

import com.google.gson.JsonPrimitive;
import com.tkisor.nekojs.api.module.ModuleApi;
import com.tkisor.nekojs.api.module.ModuleType;
import com.tkisor.nekojs.api.module.ModuleType.Member;
import com.tkisor.nekojs.api.module.ModuleType.Signature;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/// Type expression formatting for a single module. Preserve local references instead of
/// expanding definitions, including self-references in aliases and class signatures.
final class TypeScriptModuleTypes {
    private static final Pattern IDENTIFIER = Pattern.compile("[$_\\p{L}][$_\\p{L}\\p{M}\\p{Nd}]*");
    private static final Set<String> KEYWORDS = Set.of(
            "break", "case", "catch", "class", "const", "continue", "debugger", "default", "delete", "do",
            "else", "enum", "export", "extends", "false", "finally", "for", "function", "if", "import",
            "in", "instanceof", "new", "null", "return", "super", "switch", "this", "throw", "true", "try",
            "typeof", "var", "void", "while", "with", "implements", "interface", "let", "package", "private",
            "protected", "public", "static", "yield", "await", "arguments", "eval");
    private static final Set<String> INTRINSICS = Set.of(
            "Array", "ReadonlyArray", "Promise", "PromiseLike", "Record", "Map", "Set", "ReadonlyMap", "ReadonlySet",
            "WeakMap", "WeakSet", "Iterable", "IterableIterator", "Iterator", "AsyncIterable", "AsyncIterator",
            "Generator", "Error", "Date", "RegExp", "Function", "ArrayBuffer", "ArrayBufferLike", "ArrayBufferView",
            "Uint8Array", "Int8Array", "Uint16Array", "Int16Array", "Uint32Array", "Int32Array", "Float32Array",
            "Float64Array", "BigUint64Array", "BigInt64Array", "Parameters",
            "DataView", "ArrayLike", "Object", "String", "Boolean", "Number", "Symbol", "BigInt", "Partial", "Required",
            "Readonly", "Pick", "Omit", "NonNullable", "Exclude", "Extract", "Awaited", "PropertyKey", "ReturnType");

    private final Map<String, ModuleApi.Definition> definitions;
    private final Set<String> variables;

    TypeScriptModuleTypes(ModuleApi api) {
        this(api.types().stream().collect(Collectors.toMap(ModuleApi.Definition::name, type -> type)),
                api.typeImports().stream().map(ModuleApi.TypeImport::local).collect(Collectors.toSet()));
    }

    private TypeScriptModuleTypes(Map<String, ModuleApi.Definition> definitions, Set<String> variables) {
        this.definitions = definitions;
        this.variables = variables;
    }

    static boolean identifier(String name) {
        return IDENTIFIER.matcher(name).matches() && !KEYWORDS.contains(name);
    }

    private static String typeName(String name) {
        if (!identifier(name)) throw new IllegalArgumentException("Invalid type parameter or definition name: " + name);
        return name;
    }

    private TypeScriptModuleTypes withVariables(List<String> names) {
        if (names.isEmpty()) return this;
        var scoped = new HashSet<>(variables);
        scoped.addAll(names);
        return new TypeScriptModuleTypes(definitions, scoped);
    }

    private static String parameters(List<String> names) {
        return names.isEmpty() ? "" : names.stream().map(TypeScriptModuleTypes::typeName)
                .collect(Collectors.joining(", ", "<", ">"));
    }

    String definition(ModuleApi.Definition definition) {
        return typeName(definition.name()) + parameters(definition.typeParameters()) + " = "
                + withVariables(definition.typeParameters()).render(definition.type());
    }

    List<Member> members(ModuleType type) {
        return ModuleApi.members(type, definitions);
    }

    String render(ModuleType type) {
        return switch (type) {
            case ModuleType.Primitive primitive -> switch (primitive) {
                case INT, NUMBER -> "number";
                default -> primitive.name().toLowerCase(java.util.Locale.ROOT);
            };
            case ModuleType.Named named -> named(named);
            case ModuleType.Array array -> "Array<" + render(array.element()) + ">";
            case ModuleType.Tuple tuple -> tuple(tuple);
            case ModuleType.Union union -> union.members().isEmpty() ? "never" : "(" + join(union.members(), " | ") + ")";
            case ModuleType.Intersection group -> group.members().isEmpty() ? "unknown" : "(" + join(group.members(), " & ") + ")";
            case ModuleType.Literal literal -> literal(literal.value());
            case ModuleType.Shape shape -> "{ " + members(shape, false) + "}";
            case ModuleType.Refined refined -> render(refined.view());
            case ModuleType.Function function -> "{ " + function.signatures().stream().map(this::signature)
                    .collect(Collectors.joining("; ")) + "; }";
            case ModuleType.Constructor constructor -> constructor(constructor);
            default -> "unknown";
        };
    }

    private String tuple(ModuleType.Tuple tuple) {
        var result = new StringJoiner(", ", "[", "]");
        for (int i = 0; i < tuple.items().size(); i++) {
            result.add(render(tuple.items().get(i)) + (i < tuple.required() ? "" : "?"));
        }
        if (tuple.rest() != null) result.add("..." + render(tuple.rest()));
        return result.toString();
    }

    private String named(ModuleType.Named named) {
        String name = named.name();
        if (!variables.contains(name) && !definitions.containsKey(name) && !INTRINSICS.contains(name)) return "unknown";
        var definition = definitions.get(name);
        if (definition != null && named.arguments().isEmpty() && !definition.typeParameters().isEmpty()
                && variables.containsAll(definition.typeParameters())) {
            return name + parameters(definition.typeParameters());
        }
        return named.arguments().isEmpty() ? name : name + "<" + join(named.arguments(), ", ") + ">";
    }

    private static String literal(Object value) {
        if (value instanceof String string) return new JsonPrimitive(string).toString();
        if (value instanceof Number n && !Double.isFinite(n.doubleValue())) return "number";
        return value.toString();
    }

    private String join(List<ModuleType> types, String delimiter) {
        return types.stream().map(this::render).collect(Collectors.joining(delimiter));
    }

    private String members(ModuleType.Shape shape, boolean isStatic) {
        var out = new StringBuilder();
        if (!isStatic) {
            for (var call : shape.calls()) out.append(signature(call)).append("; ");
            for (var ctor : shape.constructors()) out.append("new ").append(signature(ctor)).append("; ");
        }
        for (Member member : shape.members()) {
            if (member.isStatic() != isStatic) continue;
            if (member.readonly()) out.append("readonly ");
            out.append(IDENTIFIER.matcher(member.name()).matches() ? member.name() : new JsonPrimitive(member.name()).toString());
            if (member.optional()) out.append('?');
            out.append(": ").append(render(member.type())).append("; ");
        }
        return out.toString();
    }

    private String constructor(ModuleType.Constructor constructor) {
        var out = new StringBuilder("{ ");
        var definition = definitions.get(constructor.instance().name());
        List<String> generics = definition == null ? List.of() : definition.typeParameters();
        var instance = withVariables(generics);
        if (constructor.signatures().isEmpty()) {
            out.append("new ").append(parameters(generics)).append("(): ").append(instance.named(constructor.instance())).append("; ");
        }
        for (var signature : constructor.signatures()) {
            out.append("new ").append(instance.signature(signature.typeParameters().isEmpty()
                    ? new Signature(generics, signature.parameters(), signature.returns()) : signature)).append("; ");
        }
        if (definition != null && definition.type() instanceof ModuleType.Shape shape) out.append(members(shape, true));
        return out.append('}').toString();
    }

    String signature(Signature signature) {
        var types = withVariables(signature.typeParameters());
        var values = new StringJoiner(", ", "(", ")");
        var used = new HashSet<String>();
        int minimum = signature.minimumArity();
        int index = 0;
        for (var parameter : signature.parameters()) {
            String parameterName = identifier(parameter.name()) ? parameter.name() : "arg" + index;
            while (!used.add(parameterName)) parameterName += '_';
            String type = types.render(parameter.type());
            if (parameter.variadic()) values.add("..." + parameterName + ": Array<" + type + ">");
            else if (index >= minimum) values.add(parameterName + "?: " + type);
            else values.add(parameterName + ": " + type + (parameter.optional() ? " | undefined" : ""));
            index++;
        }
        return parameters(signature.typeParameters()) + values + ": " + types.render(signature.returns());
    }
}
