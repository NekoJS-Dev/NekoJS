package com.tkisor.nekojs.core.compiler.python;

import com.tkisor.nekojs.core.compiler.python.ast.PythonNode;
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
    private final Function<PythonNode, String> expression;
    private final Function<String, String> dottedName;
    private final Function<String, IllegalArgumentException> error;
    private final PythonRuntime runtime;
    private final Map<String, String> captures = new LinkedHashMap<>();

    PythonPatterns(Supplier<String> temporary, Function<PythonNode, String> expression,
                   Function<String, String> dottedName, Function<String, IllegalArgumentException> error,
                   PythonRuntime runtime) {
        this.temporary = temporary;
        this.expression = expression;
        this.dottedName = dottedName;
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
                String expected = expression.apply(literal.value());
                if (literal.value() instanceof BoolLit || literal.value() instanceof NoneLit) {
                    terms.add(value + " === " + expected);
                } else {
                    terms.add(runtime.reference(PythonRuntime.Operation.EQUAL) + "(" + value + ", " + expected + ")");
                }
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
                terms.add("Array.isArray(" + value + ")");
                int size = sequence.elements().size();
                int star = sequence.starIndex();
                terms.add(value + (star < 0 ? ".length === " : ".length >= ") + size);
                for (int i = 0; i < size; i++) {
                    String index = star < 0 || i < star ? Integer.toString(i) : value + ".length - " + (size - i);
                    child(terms, sequence.elements().get(i), value + "[" + index + "]", bound);
                }
                if (star >= 0 && !"_".equals(sequence.starName())) {
                    terms.add(assign(slot(sequence.starName(), bound), value + ".slice(" + star + ", "
                            + value + ".length - " + (size - star) + ")"));
                }
            }
            case MappingPat mapping -> {
                runtime.need(PythonRuntime.Helper.RECORD);
                terms.add("__nekoRecord(" + value + ")");
                var fields = new ArrayList<String>();
                var keys = new HashSet<String>();
                for (int i = 0; i < mapping.keys().size(); i++) {
                    String key = expression.apply(mapping.keys().get(i));
                    if (!keys.add(key)) throw error.apply("Duplicate mapping pattern key " + key);
                    terms.add("Object.hasOwn(" + value + ", " + key + ")");
                    String name = mapping.valueNames().get(i);
                    fields.add("[" + key + "]: " + ("_".equals(name) ? temporary.get() : slot(name, bound)));
                }
                if (mapping.restName() != null) fields.add("..." + slot(mapping.restName(), bound));
                if (!fields.isEmpty()) terms.add(assign("{" + String.join(", ", fields) + "}", value));
            }
            case ClassPat cls -> {
                terms.add(value + " instanceof " + dottedName.apply(cls.className()));
                cls.keyword().forEach((key, subpattern) -> {
                    terms.add("\"" + key + "\" in " + value);
                    child(terms, subpattern, value + "." + key, bound);
                });
            }
        }
        return terms.isEmpty() ? "true" : "(" + String.join(" && ", terms) + ")";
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
