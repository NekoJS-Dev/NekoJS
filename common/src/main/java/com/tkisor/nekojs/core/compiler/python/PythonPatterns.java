package com.tkisor.nekojs.core.compiler.python;

import com.tkisor.nekojs.core.compiler.python.ast.PythonNode.*;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

/// Plans the short-circuit tests for one case. A failed test may write to scratch
/// slots but never changes a Python binding. OR alternatives share those slots.
final class PythonPatterns {
    private final Supplier<String> temporary;
    private final Function<Name, String> reference;
    private final Function<String, IllegalArgumentException> error;
    private final PythonRuntime runtime;
    private final Map<String, String> captures = new LinkedHashMap<>();

    PythonPatterns(Supplier<String> temporary, Function<Name, String> reference,
                   Function<String, IllegalArgumentException> error,
                   PythonRuntime runtime) {
        this.temporary = temporary;
        this.reference = reference;
        this.error = error;
        this.runtime = runtime;
    }

    Map<String, String> captures() { return captures; }

    String test(Pattern pattern, String subject) {
        return test(pattern, subject, new LinkedHashSet<>());
    }

    private String test(Pattern pattern, String value, Set<String> bound) {
        List<String> terms = new ArrayList<>();
        switch (pattern) {
            case LiteralPat literal -> {
                String expected = valueExpression(literal.value());
                if (literal.value() instanceof BoolLit || literal.value() instanceof NoneLit) {
                    terms.add(value + " === " + expected);
                } else {
                    terms.add(runtime.reference(PythonRuntime.Operation.EQUAL) + "(" + value + ", " + expected + ")");
                }
            }
            case AsPat as -> {
                terms.add(test(as.inner(), value, bound));
                terms.add(assign(slot(as.name(), bound), value));
            }
            case CapturePat capture -> {
                if (!capture.name().equals("_")) {
                    terms.add(assign(slot(capture.name(), bound), value));
                }
            }
            case OrPat or -> {
                var options = new ArrayList<String>();
                Set<String> names = null;
                for (Pattern alternative : or.alts()) {
                    var seen = new LinkedHashSet<>(bound);
                    options.add(test(alternative, value, seen));
                    if (names != null && !names.equals(seen)) throw error.apply("Alternative patterns bind different names");
                    names = seen;
                }
                bound.addAll(names);
                terms.add("(" + String.join(" || ", options) + ")");
            }
            case SequencePat sequence -> {
                runtime.need(PythonRuntime.Helper.SEQUENCE);
                terms.add("(Array.isArray(" + value + ") || __nekoIsRange(" + value + "))");
                int size = sequence.elements().size();
                int star = sequence.starIndex();
                terms.add(value + (star < 0 ? ".length === " : ".length >= ") + size);
                for (int i = 0; i < size; i++) {
                    String index = star < 0 || i < star ? Integer.toString(i) : value + ".length - " + (size - i);
                    child(terms, sequence.elements().get(i), value + ".at(" + index + ")", bound);
                }
                if (star >= 0 && !"_".equals(sequence.starName())) {
                    terms.add(assign(slot(sequence.starName(), bound), "__nekoSequenceSlice(" + value + ", " + star + ", "
                            + value + ".length - " + (size - star) + ")"));
                }
            }
            case MappingPat mapping -> {
                runtime.need(PythonRuntime.Helper.RECORD);
                terms.add("__nekoRecord(" + value + ")");
                var keys = new HashSet<String>();
                List<String> excluded = new ArrayList<>();
                for (int i = 0; i < mapping.keys().size(); i++) {
                    var literal = mapping.keys().get(i);
                    String key = valueExpression(literal);
                    if (literal instanceof Attribute) {
                        String captured = temporary.get();
                        terms.add(assign(captured, key));
                        key = captured;
                    } else if (!keys.add(keyIdentity(literal))) throw error.apply("Duplicate mapping pattern key " + key);
                    excluded.add(key);
                    terms.add("__nekoHas(" + value + ", " + key + ")");
                    child(terms, mapping.values().get(i),
                            runtime.reference(PythonRuntime.Operation.ITEM) + "(" + value + ", " + key + ")", bound);
                }
                if (mapping.restName() != null) {
                    runtime.need(PythonRuntime.Helper.PATTERN);
                    terms.add(assign(slot(mapping.restName(), bound),
                            "__nekoRest(" + value + ", [" + String.join(", ", excluded) + "])"));
                }
            }
            case ClassPat cls -> {
                runtime.need(PythonRuntime.Helper.TYPES);
                String type = reference.apply(cls.root()) + cls.suffix();
                if (!cls.positional().isEmpty()) {
                    String captured = temporary.get();
                    terms.add(assign(captured, type));
                    type = captured;
                }
                terms.add("__nekoInstance(" + value + ", " + type + ")");
                if (!cls.positional().isEmpty()) {
                    String keys = temporary.get();
                    var explicit = cls.keyword().keySet().stream().map(PythonExpressions::string).toList();
                    terms.add(assign(keys, "__nekoMatchArgs(" + type + ", " + cls.positional().size()
                            + ", [" + String.join(", ", explicit) + "])"));
                    for (int i = 0; i < cls.positional().size(); i++) {
                        attribute(terms, cls.positional().get(i), value, keys + "[" + i + "]", bound);
                    }
                }
                cls.keyword().forEach((key, child) -> attribute(terms, child, value, PythonExpressions.string(key), bound));
            }
        }
        return terms.isEmpty() ? "true" : "(" + String.join(" && ", terms) + ")";
    }

    private void attribute(List<String> terms, Pattern pattern, String value, String key, Set<String> bound) {
        runtime.need(PythonRuntime.Helper.PATTERN);
        String member = temporary.get();
        terms.add(assign(member, "__nekoPatternAttr(" + value + ", " + key + ")"));
        terms.add(member + " !== __nekoMissing");
        terms.add(test(pattern, member, bound));
    }

    private String valueExpression(com.tkisor.nekojs.core.compiler.python.ast.PythonNode node) {
        if (node instanceof Name name) return reference.apply(name);
        if (node instanceof Attribute attr) {
            runtime.need(PythonRuntime.Helper.ATTRIBUTES);
            return "__nekoAttr(" + valueExpression(attr.obj()) + ", " + PythonExpressions.string(attr.attr()) + ")";
        }
        return PythonExpressions.patternLiteral(node);
    }

    private static String keyIdentity(com.tkisor.nekojs.core.compiler.python.ast.PythonNode key) {
        return switch (key) {
            case BoolLit b -> b.value() ? "1" : "0";
            case IntLit n -> n.value().toString();
            case FloatLit n -> java.math.BigDecimal.valueOf(n.value()).stripTrailingZeros().toPlainString();
            case Unary u -> {
                String number = keyIdentity(u.operand());
                yield number.equals("0") ? number : "-" + number;
            }
            default -> PythonExpressions.patternLiteral(key);
        };
    }

    /// Read each property once even if the nested pattern needs several tests.
    private void child(List<String> terms, Pattern pattern, String access, Set<String> bound) {
        String value = temporary.get();
        terms.add(assign(value, access));
        terms.add(test(pattern, value, bound));
    }

    private static String assign(String target, String value) {
        return "((" + target + " = " + value + "), true)";
    }

    private String slot(String name, Set<String> bound) {
        if (!bound.add(name)) throw error.apply("Duplicate capture '" + name + "'");
        return captures.computeIfAbsent(name, key -> temporary.get());
    }
}
