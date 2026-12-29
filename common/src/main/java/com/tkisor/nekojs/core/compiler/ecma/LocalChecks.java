package com.tkisor.nekojs.core.compiler.ecma;

import com.tkisor.nekojs.api.compiler.ScriptCompileResult.Finding;
import com.tkisor.nekojs.api.module.ModuleIndex;
import com.tkisor.nekojs.core.compiler.ecma.LocalTypes.Use;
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

/// Definite local contradictions only. No host calls, evaluation or type coercions.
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
    private final List<Guard> guards = new ArrayList<>();
    private final List<Reference> writes = new ArrayList<>();
    private final Map<String, JsxIntrinsics> runtimes = new HashMap<>();

    LocalChecks(SourceText source) { this.source = source; }

    void expect(Scope scope, TypeRef target, Value actual) {
        queries.add(new Query(actual.at(), () -> check(new Use(scope, target), actual)));
    }

    void enter(Guard guard) { guards.add(guard); }
    void leave() { guards.removeLast(); }

    void assign(Reference ref, Value value) {
        writes.add(ref);
        if (value != null) queries.add(new Query(ref.at(), () -> {
            var symbol = ref.scope().resolve(ref.name());
            if (symbol != null && symbol.annotation != null) check(new Use(symbol.annotationScope, symbol.annotation), value);
        }));
    }

    void intrinsic(String runtime, ModuleIndex modules, String tag, Fields props) {
        queries.add(new Query(props.at(), () -> {
            var catalog = runtimes.computeIfAbsent(runtime, name -> JsxIntrinsics.load(modules, name));
            if (!catalog.available()) return;
            var contract = catalog.get(tag);
            if (contract == null) {
                warn(new Verdict(true, props.at(), props.at(), "Unknown JSX intrinsic '" + tag + "'"));
                return;
            }
            var verdict = compare(contract, props, 0, true);
            // The declaration belongs to another source. Anchor both positions in the caller.
            if (verdict.mismatch()) warn(new Verdict(true, verdict.at, props.at(), tag + " " + verdict.reason));
        }));
    }

    void component(Scope scope, String tag, List<TypeRef> arguments, Fields props) {
        int dot = tag.indexOf('.');
        Reference root = new Reference(props.at(), scope, dot < 0 ? tag : tag.substring(0, dot));
        queries.add(new Query(props.at(), () -> {
            Value target = root;
            int from = dot;
            while (from >= 0 && target != null && types.spend()) {
                int next = tag.indexOf('.', from + 1);
                target = member(target, tag.substring(from + 1, next < 0 ? tag.length() : next));
                from = next;
            }
            if (from < 0) invoke(scope, props.at(), target, arguments, List.of(props), false, true);
        }));
    }

    void call(Value target, List<TypeRef> arguments, List<Value> args, boolean spread) {
        if (target instanceof Reference ref) {
            queries.add(new Query(ref.at(), () -> invoke(ref.scope(), ref.at(), ref, arguments, args, spread, false)));
        } else if (target instanceof Member m) {
            var narrowed = List.copyOf(guards);
            queries.add(new Query(m.at(), () -> {
                var receiver = m.receiver();
                var symbol = receiver.scope().resolve(receiver.name());
                if (symbol == null || symbol.mutated) return;
                checkNarrowedMember(m, symbol, narrowed);
                invoke(receiver.scope(), m.at(), member(receiver, m.name()), arguments, args, spread, false);
            }));
        }
    }

    /// Only contradict a built-in method on a positively guarded local in the same function.
    private void checkNarrowedMember(Member member, Scope.Symbol symbol, List<Guard> narrowed) {
        String required = switch (member.name()) {
            case "toFixed", "toExponential", "toPrecision" -> "number";
            case "charAt", "charCodeAt", "toUpperCase", "toLowerCase", "trim", "substring" -> "string";
            default -> null;
        };
        if (required == null) return;
        for (var guard : narrowed.reversed()) {
            var ref = guard.target();
            if (member.receiver().scope().functionScope() != ref.scope().functionScope()
                    || ref.scope().resolve(ref.name()) != symbol) continue;
            if (!guard.kind().equals(required)) warn(new Verdict(true, member.property(), guard.at(),
                    "Property '" + member.name() + "' does not exist on " + guard.kind()));
            break;
        }
    }

    private Value member(Value receiver, String key) {
        if (receiver instanceof Reference ref) {
            Scope.Symbol symbol = ref.scope().resolve(ref.name());
            if (symbol == null || symbol.mutated) return null;
            receiver = symbol.members;
        }
        if (!(receiver instanceof Fields fields)) return null;
        for (var entry : fields.entries().reversed()) {
            if (!types.spend() || entry.name() == null) return null;
            if (key.equals(entry.name())) return entry.value();
        }
        return null;
    }

    private void invoke(Scope scope, int at, Value target, List<TypeRef> arguments, List<Value> args,
                        boolean spread, boolean jsx) {
        Scope.Signature signature;
        if (target instanceof Reference ref) {
            var symbol = ref.scope().resolve(ref.name());
            if (symbol == null || symbol.mutated) return;
            if (symbol.overloads != null) {
                for (var candidate : symbol.overloads) {
                    if (!types.spend() || !accepts(scope, at, candidate, arguments, args, spread, jsx).mismatch()) return;
                }
                warn(new Verdict(true, at, symbol.overloads.getFirst().at(), "No overload of '" + ref.name()
                        + "' matches these arguments"));
                return;
            }
            signature = symbol.signature;
        } else if (target instanceof FunctionValue fn) signature = fn.signature();
        else return;
        if (signature != null) warn(accepts(scope, at, signature, arguments, args, spread, jsx));
    }

    /// One unknown candidate is sufficient to suppress an overload warning. Spread arguments
    /// establish only a fixed prefix, and JSX passes props even to a parameterless component.
    private Verdict accepts(Scope scope, int at, Scope.Signature signature, List<TypeRef> arguments,
                            List<Value> args, boolean spread, boolean jsx) {
        var params = signature.parameters();
        if (!jsx) {
            if (!spread) {
                for (int i = args.size(); i < params.size(); i++) {
                    if (!types.spend()) return Verdict.UNKNOWN;
                    var param = params.get(i);
                    if (!param.optional() && !param.variadic()) return new Verdict(true, at, param.type().at(),
                            "Missing required argument '" + param.name() + "'");
                }
            }
            if (args.size() > params.size() && (params.isEmpty() || !params.getLast().variadic())) {
                return new Verdict(true, args.get(params.size()).at(), signature.at(),
                        "Expected at most " + params.size() + " arguments");
            }
        }
        if (signature.generics().size() > 64) return Verdict.UNKNOWN;
        Map<String, Use> bindings = new HashMap<>();
        var owner = signature.owner();
        for (int i = 0; i < signature.generics().size(); i++) {
            if (!types.spend()) return Verdict.UNKNOWN;
            String name = signature.generics().get(i);
            TypeRef constraint = owner.constraints.get(name);
            Use bound = constraint == null ? null : new Use(owner, constraint, Map.copyOf(bindings));
            if (i < arguments.size()) {
                Use argument = new Use(scope, arguments.get(i));
                if (bound != null && types.resolve(bound).type() instanceof Named target
                        && LocalTypes.primitive(target.name())) {
                    TypeRef actual = types.resolve(argument).type();
                    String kind = actual instanceof Literal l ? LocalTypes.kind(l.value())
                            : actual instanceof Named n && LocalTypes.primitive(n.name()) ? n.name() : null;
                    if (kind != null && !target.name().equals(kind)) {
                        return new Verdict(true, argument.type().at(), constraint.at(), "Type parameter '" + name
                                + "' expects " + target.name() + ", got " + kind);
                    }
                }
                bindings.put(name, argument);
            } else if (bound != null) bindings.put(name, bound);
        }
        for (int i = 0; i < params.size(); i++) {
            if (!types.spend()) return Verdict.UNKNOWN;
            Parameter param = params.get(i);
            Use expected = new Use(owner, param.type(), bindings);
            if (param.variadic()) {
                Use rest = types.resolve(expected);
                if (rest.type() instanceof Tuple tuple && i <= args.size()) {
                    return tuple(rest, tuple, at, args.subList(i, args.size()), spread, 0);
                }
                if (i >= args.size()) break;
                if (!(rest.type() instanceof Array array)) return Verdict.UNKNOWN;
                for (Value arg : args.subList(i, args.size())) {
                    if (!types.spend()) return Verdict.UNKNOWN;
                    Verdict v = compare(rest.child(array.element()), arg, 0);
                    if (v.mismatch()) return v;
                }
                break;
            }
            if (i >= args.size()) break;
            Verdict v = compare(expected, args.get(i), 0, jsx);
            if (v.mismatch()) return v;
        }
        return Verdict.UNKNOWN;
    }

    List<Finding> finish() {
        for (var ref : writes) {
            var symbol = ref.scope().resolve(ref.name());
            if (symbol != null) symbol.mutated = true;
        }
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
        warn(compare(target, actual, 0));
    }

    private void warn(Verdict v) {
        if (v.mismatch()) {
            var pos = source.at(v.declaration);
            findings.putIfAbsent(v.at, new Finding("NEKO-1034", "local-type", source.at(v.at), pos,
                    v.reason + " (declared at " + (pos.line() + 1) + ":" + (pos.column() + 1) + ")"));
        }
    }

    private Verdict compare(Use input, Value value, int depth) {
        return compare(input, value, depth, false);
    }

    private Verdict compare(Use input, Value value, int depth, boolean props) {
        if (depth > 32 || !types.spend() || !(value instanceof Scalar || value instanceof Fields || value instanceof Elements)) {
            return Verdict.UNKNOWN;
        }
        Use use = types.resolve(input);
        TypeRef type = use.type();
        if (type instanceof Opaque) return Verdict.UNKNOWN;
        String actual = value instanceof Fields ? "object" : value instanceof Elements ? "array"
                : LocalTypes.kind(((Scalar) value).value());
        if (type instanceof Union union) {
            if (union.choices().size() > 64) return Verdict.UNKNOWN;
            var alternatives = new ArrayList<String>();
            for (TypeRef choice : union.choices()) {
                var option = compare(use.child(choice), value, depth + 1, props);
                if (!option.mismatch()) return option;
                if (choice instanceof Literal l) alternatives.add(String.valueOf(l.value()));
            }
            String expected = alternatives.size() == union.choices().size() ? String.join(" | ", alternatives) : "declared union";
            return mismatch(type, value, expected, actual);
        }
        if (type instanceof Named n && n.arguments().isEmpty() && switch (n.name()) {
            case "string", "number", "boolean", "void", "null", "undefined", "symbol", "bigint" -> true;
            default -> false;
        }) {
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
        if (type instanceof Tuple tuple) {
            if (!(value instanceof Elements elements)) return mismatch(type, value, "tuple", actual);
            return tuple(use, tuple, value.at(), elements.items(), false, depth);
        }
        var fields = types.properties(use);
        if (fields == null) return Verdict.UNKNOWN;
        if (actual.equals("null")) return mismatch(type, value, "object", actual);
        if (!(value instanceof Fields object)) return Verdict.UNKNOWN;
        Map<String, Value> known = new LinkedHashMap<>();
        boolean open = false;
        for (Property entry : object.entries()) {
            if (!types.spend()) return Verdict.UNKNOWN;
            if (entry.name() == null) {
                known.clear();
                open = true;
            } else known.put(entry.name(), entry.value());
        }
        for (var field : fields.fields()) {
            var key = field.declaration();
            Value supplied = fields.index() == null ? known.remove(key.name()) : known.get(key.name());
            if (supplied == null) {
                if (!key.optional() && !open && !OBJECT_METHODS.contains(key.name())) return new Verdict(true, value.at(), key.at(), "Missing required field '" + key.name() + "'");
                continue;
            }
            Verdict verdict = compare(field.type(), supplied, depth + 1);
            if (verdict.mismatch()) return new Verdict(true, verdict.at, key.at(), key.name() + " " + verdict.reason);
        }
        if (fields.index() != null) {
            for (Value item : known.values()) {
                if (!types.spend()) return Verdict.UNKNOWN;
                Verdict verdict = compare(fields.index(), item, depth + 1);
                if (verdict.mismatch()) return verdict;
            }
        } else if (props) {
            for (var entry : known.entrySet()) {
                String key = entry.getKey();
                if (key.indexOf('-') >= 0 || key.equals("key")) continue;
                return new Verdict(true, entry.getValue().at(), type.at(), "Unknown JSX property '" + key + "'");
            }
        }
        return Verdict.UNKNOWN;
    }

    private Verdict tuple(Use use, Tuple tuple, int at, List<Value> args, boolean spread, int depth) {
        for (int i = 0; i < args.size(); i++) {
            if (!types.spend() || args.get(i) instanceof Spread) return Verdict.UNKNOWN;
            Use target;
            if (i < tuple.items().size()) target = use.child(tuple.items().get(i));
            else {
                if (tuple.rest() == null) return new Verdict(true, args.get(i).at(), tuple.at(),
                        "Expected at most " + tuple.items().size() + " tuple elements");
                Use tail = types.resolve(use.child(tuple.rest()));
                if (!(tail.type() instanceof Array array)) return Verdict.UNKNOWN;
                target = tail.child(array.element());
            }
            Verdict item = compare(target, args.get(i), depth + 1);
            if (item.mismatch()) return item;
        }
        if (!spread && args.size() < tuple.required()) return new Verdict(true, at, tuple.at(),
                "Expected at least " + tuple.required() + " tuple elements");
        return Verdict.UNKNOWN;
    }

    private Verdict mismatch(TypeRef type, Value value, String expected, String actual) {
        String summary = expected.length() > 120 ? expected.substring(0, 117) + "..." : expected;
        return new Verdict(true, value.at(), type.at(), "expects " + summary + ", got " + actual);
    }
}
