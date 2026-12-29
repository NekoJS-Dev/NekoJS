package com.tkisor.nekojs.core.compiler.python;

import com.tkisor.nekojs.core.compiler.js.JsCode;
import com.tkisor.nekojs.core.compiler.python.PythonRuntime.Helper;
import com.tkisor.nekojs.core.compiler.python.PythonRuntime.Operation;
import com.tkisor.nekojs.core.compiler.python.ast.PythonNode;
import com.tkisor.nekojs.core.compiler.python.ast.PythonNode.*;

import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import static com.tkisor.nekojs.core.compiler.python.PythonRuntime.BUILTIN_EXCEPTIONS;

/// Expression trees retain their child origins through argument reordering and
/// helper dispatch. A compound expression always owns its parentheses.
final class PythonExpressions {
    static final Set<String> BITWISE_AND_DIFFERENCE = Set.of("&", "^", "<<", ">>", "-");
    static final Set<String> BUILTIN_TYPES = Set.of(
            "int", "float", "str", "bool", "list", "dict", "set", "tuple", "frozenset", "range");
    private final PythonLowerer function;
    private final PythonRuntime runtime;
    private final PythonOrigins origins;
    private final PythonModuleBindings bindings;
    private final PythonInvocations calls;
    private int anchor = -1;

    PythonExpressions(PythonLowerer function, PythonRuntime runtime, PythonOrigins origins, PythonModuleBindings bindings) {
        this.function = function;
        this.runtime = runtime;
        this.origins = origins;
        this.bindings = bindings;
        calls = new PythonInvocations(this, bindings, runtime);
    }

    JsCode js(Object... parts) { return JsCode.compose(anchor, parts); }
    JsCode join(List<JsCode> parts, String separator) { return JsCode.join(parts, separator, anchor); }
    IllegalArgumentException error(String message) { return function.error(anchor, message); }
    private String op(Operation operation) { return runtime.reference(operation); }

    private JsCode at(Object node, Supplier<JsCode> body) {
        int previous = anchor;
        int source = origins.anchor(node);
        if (source >= 0) anchor = source;
        try {
            return body.get();
        } finally {
            anchor = previous;
        }
    }

    JsCode lower(PythonNode node) {
        return at(node, () -> expression(node));
    }

    static String literal(PythonNode value) {
        return switch (value) {
            case IntLit l -> l.value().toString() + (l.value().bitLength() > 53 ? "n" : "");
            case FloatLit l -> Double.toString(l.value());
            case StrLit l -> string(l.value());
            case BoolLit l -> Boolean.toString(l.value());
            case NoneLit ignored -> "null";
            default -> null;
        };
    }

    static String patternLiteral(PythonNode value) {
        if (value instanceof Unary u) return "(" + u.op() + literal(u.operand()) + ")";
        return literal(value);
    }

    private JsCode expression(PythonNode node) {
        String literal = literal(node);
        if (literal != null) return js(literal);
        return switch (node) {
            case Name name -> js(function.reference(name));
            case Attribute a -> calls.attribute(a);
            case Index ix -> {
                JsCode obj = lower(ix.obj());
                if (ix.index() instanceof Slice slice) {
                    yield js(op(Operation.SLICE), "(", obj, ", ", optional(slice.lower()), ", ",
                            optional(slice.upper()), ", ", optional(slice.step()), ")");
                }
                yield js(op(Operation.ITEM), "(", obj, ", ", lower(ix.index()), ")");
            }
            case Slice slice -> {
                runtime.need(Helper.SLICE);
                yield js("new __nekoSliceSpec(", optional(slice.lower()), ", ", optional(slice.upper()), ", ", optional(slice.step()), ")");
            }
            case Call call -> calls.lower(call);
            case Unary u -> switch (u.op()) {
                case "await" -> js("(await ", lower(u.operand()), ")");
                case "not" -> js("(!", op(Operation.TRUTHY), "(", lower(u.operand()), "))");
                case "+" -> js(op(Operation.POSITIVE), "(", lower(u.operand()), ")");
                case "~" -> js(op(Operation.BITS), "(", lower(u.operand()), ", -1, \"^\")");
                default -> js("(", u.op(), lower(u.operand()), ")");
            };
            case Binary b -> binary(b);
            case Compare c -> comparison(c);
            case Ternary t -> js("(", op(Operation.TRUTHY), "(", lower(t.cond()), ") ? ",
                    lower(t.ifTrue()), " : ", lower(t.ifFalse()), ")");
            case Walrus w -> js("(", function.namedLocal(w.name()), " = ", lower(w.value()), ")");
            case GenExp g -> comprehension(g.clauses(), g.element());
            case Starred s -> s.dictSpread() ? js("...", lower(s.value())) : js("...", op(Operation.ITER), "(", lower(s.value()), ")");
            case ListLit l -> js("[", arguments(l.elements()), "]");
            case TupleLit l -> {
                runtime.need(Helper.SEQUENCE);
                yield js("__nekoTuple([", arguments(l.elements()), "])");
            }
            case DictLit d -> dictionary(d);
            case SetLit l -> {
                runtime.need(Helper.SET);
                yield js("new __nekoSet([", arguments(l.elements()), "])");
            }
            case Lambda lambda -> function.lambda(lambda);
            case ListComp c -> js("Array.from(", comprehension(c.clauses(), c.element()), ")");
            case Yield y -> y.from()
                    ? js("((yield* ", op(Operation.DELEGATE), "(", lower(y.value()), ")) ?? null)")
                    : js("((yield ", optional(y.value()), ") ?? null)");
            case DictComp c -> {
                runtime.need(Helper.DICT);
                JsCode entries = c.key() instanceof Starred spread
                        ? comprehension(c.clauses(), js("__nekoMappingEntries(", lower(spread.value()), ")"), true)
                        : comprehension(c.clauses(), js("[", lower(c.key()), ", ", lower(c.value()), "]"), false);
                yield js(op(Operation.DICT), "(", entries, ")");
            }
            case SetComp c -> {
                runtime.need(Helper.SET);
                yield js("new __nekoSet(", comprehension(c.clauses(), c.element()), ")");
            }
            case FString f -> template(f);
            case Formatted f -> js(op(Operation.FMT), "(", lower(f.expr()), ", ",
                    optional(f.spec()), ", ",
                    f.conv() == null ? "null" : string(f.conv()), ", ", displayHint(f.expr()), ")");
            default -> throw error("Unsupported Python expression " + node.getClass().getSimpleName());
        };
    }

    private JsCode optional(PythonNode value) { return value == null ? js("null") : lower(value); }

    JsCode arguments(List<PythonNode> args) {
        var values = new ArrayList<JsCode>(args.size());
        for (var arg : args) values.add(lower(arg));
        return join(values, ", ");
    }

    /// Keep large literals flat. Each spread is consumed immediately so the next
    /// expression can mutate its source without changing earlier entries.
    private JsCode dictionary(DictLit dict) {
        runtime.need(Helper.DICTIONARY);
        if (dict.keys().isEmpty()) return js("__nekoEmptyDict()");
        var entries = new ArrayList<JsCode>(dict.keys().size());
        for (int i = 0; i < dict.keys().size(); i++) {
            var key = dict.keys().get(i);
            if (key instanceof Starred spread) {
                runtime.need(Helper.DICT);
                entries.add(js("...__nekoMappingEntries(", lower(spread.value()), ")"));
            } else {
                entries.add(js("[", lower(key), ", ", lower(dict.values().get(i)), "]"));
            }
        }
        return js("__nekoLiteral([", join(entries, ", "), "])");
    }

    private JsCode binary(Binary b) {
        JsCode left = lower(b.left());
        String operator = b.op();
        if (operator.equals("and") || operator.equals("or")) {
            String tmp = function.temporary();
            JsCode right = lower(b.right());
            boolean and = operator.equals("and");
            return js("(", op(Operation.TRUTHY), "(", tmp, " = ", left, ") ? ",
                    and ? right : tmp, " : ", and ? tmp : right, ")");
        }
        JsCode right = lower(b.right());
        boolean floating = floating(b);
        if (BITWISE_AND_DIFFERENCE.contains(operator)) {
            return js(op(Operation.BITS), "(", left, ", ", right, ", ", string(operator), floating ? ", false, true)" : ")");
        }
        Operation helper = switch (operator) {
            case "|" -> Operation.UNION;
            case "//" -> Operation.FLOOR_DIV;
            case "/" -> Operation.DIV;
            case "%" -> Operation.MOD;
            case "*" -> Operation.MUL;
            case "**" -> Operation.POWER;
            case "+" -> Operation.ADD;
            case "@" -> Operation.MATMUL;
            default -> null;
        };
        if (helper == null) return js("(", left, " ", operator, " ", right, ")");
        String hint = !floating ? "" : switch (operator) {
            case "+" , "//", "%" -> ", true";
            case "*" -> ", false, true";
            case "**" -> ", undefined, true";
            default -> "";
        };
        return js("(", op(helper), "(", left, ", ", right, hint, "))");
    }

    /// For adjacent tests the shared operand is captured once, in the branch
    /// which needs it. A yield or a host call stays in its original function.
    private JsCode comparison(Compare comparison) {
        JsCode left = lower(comparison.left());
        var steps = comparison.steps();
        var tests = new ArrayList<JsCode>();
        String temp = null;
        for (int i = 0; i < steps.size(); i++) {
            var step = steps.get(i);
            JsCode right = lower(step.right());
            JsCode next = right;
            if (i + 1 < steps.size() && literal(step.right()) == null) {
                if (temp == null) temp = function.temporary();
                next = js(temp);
                right = js("(", temp, " = ", right, ")");
            }
            tests.add(test(left, step, right));
            left = next;
        }
        return tests.size() == 1 ? tests.getFirst() : js("(", join(tests, " && "), ")");
    }

    private JsCode test(JsCode left, Comparison step, JsCode right) {
        return at(step, () -> switch (step.op()) {
            case "in" -> js(op(Operation.IN), "(", left, ", ", right, ")");
            case "not in" -> js("(!", op(Operation.IN), "(", left, ", ", right, "))");
            case "==" -> js(op(Operation.EQUAL), "(", left, ", ", right, ")");
            case "!=" -> js("(!", op(Operation.EQUAL), "(", left, ", ", right, "))");
            case "is" -> js("(", left, " === ", right, ")");
            case "is not" -> js("(", left, " !== ", right, ")");
            default -> {
                runtime.need(Helper.ORDER);
                yield js("__nekoOrder(", left, ", ", right, ", ", string(step.op()), ")");
            }
        });
    }

    String typeOf() { return function.typeOf(); }

    String builtinType(String name) { return function.builtinType(name); }

    JsCode superMember(String key) { return js(function.superMember(key)); }

    boolean isSuper(PythonNode node) {
        return node instanceof Call call && call.func() instanceof Name name && "super".equals(name.id())
                && !bindings.isBound(name) && call.args().isEmpty();
    }

    JsCode receiver(PythonNode node) {
        return node instanceof IntLit || node instanceof FloatLit ? js("(", lower(node), ")") : lower(node);
    }

    /// The outer iterator is acquired eagerly. Nested iterators are created
    /// inside their enclosing loop, after all preceding filters succeed.
    private JsCode comprehension(List<CompClause> clauses, PythonNode element) {
        if (element instanceof Starred spread) {
            return comprehension(clauses, js(op(Operation.ITER), "(", lower(spread.value()), ")"), true);
        }
        return comprehension(clauses, lower(element), false);
    }

    private JsCode comprehension(List<CompClause> clauses, JsCode element, boolean spread) {
        var outer = (ForComp) clauses.getFirst();
        var body = new ArrayList<JsCode>();
        body.add(js("((function* ($outer) {\n"));
        int depth = 1;
        for (CompClause clause : clauses) {
            String pad = "  ".repeat(depth++);
            if (clause instanceof ForComp loop) {
                JsCode iter = loop == outer ? js("$outer") : js(op(Operation.ITER), "(", lower(loop.iter()), ")");
                boolean simple = loop.target() instanceof Name;
                String item = simple ? function.emitTarget(loop.target()) : "$item" + depth;
                body.add(js(pad, "for (var ", item, " of ", iter, ") {\n"));
                if (!simple) body.add(function.comprehensionAssignment(loop.target(), item, depth));
            } else if (clause instanceof IfComp guard) {
                body.add(js(pad, "if (", op(Operation.TRUTHY), "(", lower(guard.cond()), ")) {\n"));
            }
        }
        body.add(js("  ".repeat(depth), spread ? "yield* " : "yield ", element, ";\n"));
        while (--depth > 0) body.add(js("  ".repeat(depth), "}\n"));
        body.add(js("}).call(this, ", op(Operation.ITER), "(", lower(outer.iter()), ")[Symbol.iterator]()))"));
        return new JsCode.Sequence(body);
    }

    /// Both numeric types cross the host boundary as primitive JS numbers. Carry
    /// known float origins separately where Python observes the spelling or type.
    String displayHint(PythonNode value) {
        if (value instanceof ListLit list) return displayHints(list.elements());
        if (value instanceof TupleLit tuple) return displayHints(tuple.elements());
        return floating(value) ? "true" : "null";
    }

    String displayHints(List<PythonNode> values) {
        if (values.stream().anyMatch(Starred.class::isInstance)) return "null";
        var hints = values.stream().map(this::displayHint).toList();
        if (hints.stream().allMatch("null"::equals)) return "null";
        return "[" + String.join(", ", hints) + "]";
    }

    /// Definitions may form cycles or share subexpressions through aliases.
    /// Inspect each expression at most once, independent of the alias depth.
    private boolean floating(PythonNode value) {
        if (value instanceof FloatLit) return true;
        if (value == null || literal(value) != null) return false;
        Set<PythonNode> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        var pending = new ArrayDeque<PythonNode>();
        pending.push(value);
        while (!pending.isEmpty()) {
            var node = pending.pop();
            if (!seen.add(node)) continue;
            switch (node) {
                case FloatLit ignored -> { return true; }
                case Name name -> {
                    if (bindings.definition(name) instanceof Assign a && a.targets().size() == 1
                            && a.targets().getFirst() instanceof Name && a.value() != null) pending.push(a.value());
                }
                case Unary u -> {
                    if (!u.op().equals("not")) pending.push(u.operand());
                }
                case Binary b -> {
                    switch (b.op()) {
                        case "/" -> { return true; }
                        case "+", "-", "*", "//", "%", "**" -> {
                            pending.push(b.right());
                            pending.push(b.left());
                        }
                    }
                }
                case Call c -> {
                    if (c.func() instanceof Name n && !bindings.isBound(n)) {
                        if ("float".equals(n.id())) return true;
                        if ("round".equals(n.id()) && c.args().size() == 2) pending.push(c.args().getFirst());
                    }
                }
                default -> {}
            }
        }
        return false;
    }

    JsCode display(String name, PythonNode value) {
        String hint = displayHint(value);
        return js(name, "(", lower(value), hint.equals("null") ? "" : ", " + hint, ")");
    }

    JsCode exceptions(List<PythonNode> types, String name) {
        runtime.need(Helper.HANDLERS);
        var choices = types.size() == 1 ? lower(types.getFirst()) : js("__nekoTuple([", arguments(types), "])");
        return js("__nekoCatch(", name, ", ", choices, ")");
    }

    private JsCode template(FString f) {
        var pieces = new ArrayList<JsCode>();
        pieces.add(js("`"));
        for (var part : f.parts()) {
            if (part instanceof StrLit text) {
                pieces.add(js(text.value().replace("\\", "\\\\").replace("`", "\\`")
                        .replace("${", "\\${").replace("\n", "\\n").replace("\r", "\\r")
                        .replace("\u2028", "\\u2028").replace("\u2029", "\\u2029")));
            } else if (part instanceof Formatted || part instanceof IntLit) {
                pieces.add(js("${", lower(part), "}"));
            } else {
                pieces.add(js("${", display(op(Operation.PY_STR), part), "}"));
            }
        }
        pieces.add(js("`"));
        return new JsCode.Sequence(pieces);
    }

    static String string(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 2).append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (Character.isHighSurrogate(c) && i + 1 < s.length() && Character.isLowSurrogate(s.charAt(i + 1))) {
                        sb.append(c).append(s.charAt(++i));
                    } else if (c < 0x20 || c == 0x2028 || c == 0x2029 || Character.isSurrogate(c)) {
                        sb.append("\\u").append(Integer.toHexString(0x10000 | c), 1, 5);
                    } else sb.append(c);
                }
            }
        }
        return sb.append('"').toString();
    }
}
