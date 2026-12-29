package com.tkisor.nekojs.core.compiler.ecma;

import com.tkisor.nekojs.core.compiler.ecma.LocalTypes.Use;
import com.tkisor.nekojs.api.compiler.ScriptCompileResult.Finding;
import com.tkisor.nekojs.core.compiler.source.SourceText;
import com.tkisor.nekojs.core.types.TypeRef;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.tkisor.nekojs.core.compiler.ecma.Syntax.*;
import static com.tkisor.nekojs.core.types.TypeRef.*;

/// Definite local contradictions only. No host calls, evaluation, type coercions or flow assumptions.
/// Queries run after the last declaration so later shadowing and overloads are visible.
final class LocalChecks {
    private record Verdict(boolean known, int at, int declaration, String reason) {
        static final Verdict UNKNOWN = new Verdict(false, -1, -1, "");
        static final Verdict MATCH = new Verdict(true, -1, -1, "");
        boolean mismatch() { return known && at >= 0; }
    }

    private static final int MAX_FINDINGS = 20;
    private static final Set<String> OBJECT_METHODS = Set.of("toString", "valueOf", "toLocaleString",
            "hasOwnProperty", "isPrototypeOf", "propertyIsEnumerable", "constructor");
    private record Query(int at, Runnable evaluate) {}
    private final SourceText source;
    private final LocalTypes types = new LocalTypes();
    private final List<Query> queries = new ArrayList<>();
    private final Map<Integer, Finding> findings = new LinkedHashMap<>();

    LocalChecks(SourceText source) { this.source = source; }

    void expect(Scope scope, TypeRef target, Value actual) {
        queries.add(new Query(actual.at(), () -> check(new Use(scope, target), actual)));
    }

    void assign(Reference ref, Value value) {
        queries.add(new Query(ref.at(), () -> {
            var symbol = ref.scope().resolve(ref.name());
            if (symbol != null && symbol.annotation != null) check(new Use(symbol.annotationScope, symbol.annotation), value);
        }));
    }

    void call(Reference ref, List<TypeRef> typeArguments, List<Value> args) {
        queries.add(new Query(ref.at(), () -> {
            var symbol = ref.scope().resolve(ref.name());
            if (symbol == null || symbol.overloaded || symbol.signature == null) return;
            var signature = symbol.signature;
            Map<String, Use> parameters = Map.of();
            if (!typeArguments.isEmpty()) {
                parameters = new HashMap<>();
                for (int i = 0; i < Math.min(signature.generics().size(), typeArguments.size()); i++) {
                    parameters.put(signature.generics().get(i), new Use(ref.scope(), typeArguments.get(i)));
                }
            }
            for (int i = 0; i < Math.min(signature.parameters().size(), args.size()); i++) {
                check(new Use(signature.owner(), signature.parameters().get(i), parameters), args.get(i));
            }
        }));
    }

    List<Finding> finish() {
        for (Query query : queries) {
            if (findings.size() >= MAX_FINDINGS || !types.spend()) break;
            try {
                query.evaluate().run();
            } catch (RuntimeException failure) {
                // Warnings are advisory. Syntax and explicit schema generation run
                // outside this boundary and must still fail preparation normally.
                var position = source.at(query.at());
                findings.put(query.at(), new Finding("NEKO-1034", "local-type-incomplete", position, position,
                        "Local type checking stopped after an internal error ("
                                + failure.getClass().getSimpleName() + "). Check this file with tsc."));
                break;
            }
        }
        return List.copyOf(findings.values());
    }

    private void check(Use target, Value actual) {
        if (findings.size() >= MAX_FINDINGS) return;
        Verdict v = compare(target, actual, 0);
        if (v.mismatch()) {
            var pos = source.at(v.declaration);
            findings.putIfAbsent(v.at, new Finding("NEKO-1034", "local-type", source.at(v.at), pos,
                    v.reason + " (declared at " + (pos.line() + 1) + ":" + (pos.column() + 1) + ")"));
        }
    }

    private Verdict compare(Use input, Value value, int depth) {
        if (depth > 32 || !types.spend() || !(value instanceof Scalar || value instanceof Fields || value instanceof Elements)) {
            return Verdict.UNKNOWN;
        }
        if (value instanceof Scalar scalar && scalar.value() == null) return Verdict.UNKNOWN;
        Use use = types.resolve(input);
        TypeRef type = use.type();
        if (type instanceof Opaque) return Verdict.UNKNOWN;
        String actual = value instanceof Fields ? "object" : value instanceof Elements ? "array"
                : LocalTypes.kind(((Scalar) value).value());
        if (type instanceof Union union) {
            if (union.choices().size() > 64) return Verdict.UNKNOWN;
            var alternatives = new ArrayList<String>();
            for (TypeRef choice : union.choices()) {
                var option = compare(use.child(choice), value, depth + 1);
                if (!option.mismatch()) return option;
                if (choice instanceof Literal l) alternatives.add(String.valueOf(l.value()));
            }
            String expected = alternatives.size() == union.choices().size() ? String.join(" | ", alternatives) : "declared union";
            return mismatch(type, value, expected, actual);
        }
        if (type instanceof Named n) {
            if (!LocalTypes.primitive(n.name()) || !n.arguments().isEmpty()) return Verdict.UNKNOWN;
            return n.name().equals(actual) ? Verdict.MATCH : mismatch(type, value, n.name(), actual);
        }
        if (type instanceof Literal literal) {
            return value instanceof Scalar s && LocalTypes.sameLiteral(s.value(), literal.value())
                    ? Verdict.MATCH : mismatch(type, value, String.valueOf(literal.value()), actual);
        }
        if (type instanceof Enumeration enumeration) {
            if (!(value instanceof Scalar s) || s.value() instanceof Double) return Verdict.UNKNOWN;
            return enumeration.values().contains(s.value()) ? Verdict.MATCH : mismatch(type, value, enumeration.name(), actual);
        }
        if (type instanceof Array array) {
            if (!(value instanceof Elements elements)) return mismatch(type, value, "array", actual);
            for (Value item : elements.items()) {
                Verdict v = compare(use.child(array.element()), item, depth + 1);
                if (v.mismatch()) return v;
            }
            return Verdict.UNKNOWN;
        }
        var fields = types.fields(use);
        if (fields == null || !(value instanceof Fields object)) return Verdict.UNKNOWN;
        Map<String, Value> known = new HashMap<>();
        boolean open = false;
        for (Property entry : object.entries()) {
            if (entry.name() == null) {
                known.clear();
                open = true;
            } else known.put(entry.name(), entry.value());
        }
        for (var field : fields) {
            var key = field.declaration();
            Value supplied = known.get(key.name());
            if (supplied == null) {
                if (!key.optional() && !open && !OBJECT_METHODS.contains(key.name())) return new Verdict(true, value.at(), key.at(), "Missing required field '" + key.name() + "'");
                continue;
            }
            Verdict verdict = compare(field.type(), supplied, depth + 1);
            if (verdict.mismatch()) return new Verdict(true, verdict.at, key.at(), key.name() + " " + verdict.reason);
        }
        return Verdict.UNKNOWN;
    }

    private Verdict mismatch(TypeRef type, Value value, String expected, String actual) {
        String summary = expected.length() > 120 ? expected.substring(0, 117) + "..." : expected;
        return new Verdict(true, value.at(), type.at(), "expects " + summary + ", got " + actual);
    }
}
