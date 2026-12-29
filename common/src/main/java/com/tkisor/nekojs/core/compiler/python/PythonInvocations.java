package com.tkisor.nekojs.core.compiler.python;

import com.tkisor.nekojs.core.compiler.js.JsCode;
import com.tkisor.nekojs.core.compiler.python.PythonRuntime.Helper;
import com.tkisor.nekojs.core.compiler.python.PythonRuntime.Operation;
import com.tkisor.nekojs.core.compiler.python.ast.PythonNode;
import com.tkisor.nekojs.core.compiler.python.ast.PythonNode.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.tkisor.nekojs.core.compiler.python.PythonExpressions.string;

/// Receiver lookup and keyword binding use the selected callable. Host methods
/// and imports retain the JavaScript positional calling convention.
record PythonInvocations(PythonExpressions expressions, PythonModuleBindings bindings, PythonRuntime runtime) {
    private JsCode js(Object... parts) { return expressions.js(parts); }
    private String op(Operation operation) { return runtime.reference(operation); }
    private IllegalArgumentException error(String message) { return expressions.error(message); }

    JsCode lower(Call call) {
        List<PythonNode> args = new ArrayList<>();
        Map<String, PythonNode> keywords = new LinkedHashMap<>();
        boolean spread = false;
        for (PythonNode arg : call.args()) {
            if (arg instanceof Kwarg kw) keywords.put(kw.name(), kw.value());
            else if (arg instanceof Starred star && star.dictSpread()) spread = true;
            else args.add(arg);
        }
        boolean named = !keywords.isEmpty() || spread;
        if (call.func() instanceof Name name && !bindings.isBound(name)) {
            if (named) {
                Set<String> allowed = switch (name.id()) {
                    case "sorted" -> Set.of("key", "reverse");
                    case "zip" -> Set.of("strict");
                    case "min", "max" -> Set.of("key", "default");
                    case "print" -> Set.of("sep", "end");
                    default -> Set.of();
                };
                if (spread || !allowed.containsAll(keywords.keySet())) {
                    throw error("Unsupported keyword arguments to '" + name.id() + "()'");
                }
            }
            JsCode result = builtin(name.id(), args, keywords);
            if (result != null) return result;
        }
        boolean construct = bindings.isConstructor(call.func());
        if (!named && !construct && call.func() instanceof Attribute attr) {
            return method(attr, args);
        }
        JsCode func = expressions.lower(call.func());
        JsCode positional = expressions.arguments(args);
        if (!named) return js(construct ? "new " : "", func, "(", positional, ")");
        if (call.func() instanceof Attribute attr && attr.obj() instanceof Name name && bindings.external(name)
                || call.func() instanceof Name target && bindings.external(target)) {
            throw error("Python keyword arguments require a local Python callable");
        }
        return js("__nekoKeywordTarget(", func, ")(", positional, args.isEmpty() ? "" : ", ", carrier(call.args()), ")");
    }

    private JsCode carrier(List<PythonNode> arguments) {
        runtime.need(Helper.KEYWORDS);
        var parts = new ArrayList<JsCode>();
        parts.add(js("new __nekoKeywords()"));
        for (var argument : arguments) {
            if (argument instanceof Kwarg kw) {
                parts.add(js(".set(", string(kw.name()), ", ", expressions.lower(kw.value()), ")"));
            } else if (argument instanceof Starred spread && spread.dictSpread()) {
                parts.add(js(".merge(", expressions.lower(spread.value()), ")"));
            }
        }
        return expressions.join(parts, "");
    }

    JsCode attribute(Attribute attr) {
        if (expressions.isSuper(attr.obj())) return expressions.superMember(attr.attr());
        JsCode receiver = expressions.receiver(attr.obj());
        if (bindings.isNamespace(attr.obj())) return js(receiver, ".", attr.attr());
        var method = PythonMethods.find(attr.attr());
        if (method != null) {
            return js("__nekoMethod(", receiver, ", ", string(method.key), ", ", runtime.fallback(method), ", " + method.min + ", " + method.max + ")");
        }
        runtime.need(Helper.ATTRIBUTES);
        return js("__nekoAttr(", receiver, ", ", string(attr.attr()), ")");
    }

    private JsCode method(Attribute attr, List<PythonNode> args) {
        JsCode values = expressions.arguments(args);
        if (!expressions.isSuper(attr.obj()) && (bindings.isNamespace(attr.obj()) || PythonMethods.find(attr.attr()) == null)) {
            return js(expressions.receiver(attr.obj()), ".", attr.attr(), "(", values, ")");
        }
        return js(attribute(attr), "(", values, ")");
    }

    private JsCode helper(Operation operation, List<PythonNode> args) {
        return js(op(operation), "(", expressions.arguments(args), ")");
    }

    private JsCode builtin(String name, List<PythonNode> args, Map<String, PythonNode> kw) {
        int size = args.size();
        switch (name) {
            case "print" -> {
                runtime.need(Helper.PRINT);
                return js("__nekoPrint([", expressions.arguments(args), "], ", options(kw), ", ", expressions.displayHints(args), ")");
            }
            case "sorted" -> {
                if (size != 1) throw error("python sorted() requires one positional argument");
                return js(op(Operation.SORT), "(", expressions.lower(args.getFirst()), ", ", options(kw), ")");
            }
            case "min", "max" -> {
                if (size == 0) throw error("python " + name + "() needs an argument");
                return js(op(Operation.EXTREME), "([", expressions.arguments(args), "], ",
                        Boolean.toString(name.equals("max")), ", ", options(kw), ")");
            }
            case "range" -> { return helper(Operation.RANGE, args); }
            case "zip" -> {
                if (kw.isEmpty()) return helper(Operation.ZIP, args);
                runtime.need(Helper.ZIP);
                return js("__nekoZipRows([", expressions.arguments(args), "], ", expressions.lower(kw.get("strict")), ")");
            }
            case "int" -> {
                if (size > 2) throw error("Python int() expects at most two arguments");
                return size == 0 ? js("0") : helper(Operation.INT, args);
            }
            case "list", "tuple", "set", "frozenset" -> {
                if (size > 1) throw error("Python " + name + "() accepts at most one argument");
                runtime.need(Helper.SEQUENCE);
                return js(expressions.builtinType(name), "(", expressions.arguments(args), ")");
            }
            case "dict" -> {
                if (size > 1) throw error("Python dict() accepts at most one positional argument");
                return helper(Operation.DICT, args);
            }
            case "enumerate", "next", "round" -> {
                if (size != 1 && size != 2) throw error("Python " + name + "() expects one or two arguments");
                return helper(switch (name) {
                    case "enumerate" -> Operation.ENUMERATE;
                    case "next" -> Operation.NEXT;
                    default -> Operation.ROUND;
                }, args);
            }
            case "str", "bool", "float" -> {
                if (size == 0) return js(name.equals("str") ? "\"\"" : name.equals("float") ? "0" : "false");
            }
            case "sum" -> {
                if (size != 1 && size != 2) throw error("Python sum() expects one or two arguments");
                return helper(Operation.SUM, args);
            }
            case "map", "filter" -> {
                if (size < 2 || size > 2 && name.equals("filter")) throw error("Invalid arity for Python " + name + "()");
                return helper(name.equals("map") ? Operation.MAP : Operation.FILTER, args);
            }
            case "getattr", "hasattr", "setattr", "delattr" -> {
                runtime.need(Helper.ATTRIBUTES);
                String target = switch (name) {
                    case "getattr" -> "__nekoAttr";
                    case "hasattr" -> "__nekoHasAttr";
                    case "setattr" -> "__nekoSetAttr";
                    default -> "__nekoDelAttr";
                };
                return js(target, "(", expressions.arguments(args), ")");
            }
            case "isinstance", "divmod", "format", "pow" -> {
                boolean spread = args.stream().anyMatch(Starred.class::isInstance);
                if (!spread && size != 2 && !(name.equals("pow") && size == 3)) throw error("Python " + name + "() expects two arguments");
                return switch (name) {
                    case "isinstance" -> {
                        runtime.need(Helper.TYPES);
                        yield js("__nekoInstance(", expressions.arguments(args), spread ? "" : ", " + expressions.displayHint(args.getFirst()), ")");
                    }
                    case "divmod" -> helper(Operation.DIVMOD, args);
                    case "format" -> js(op(Operation.FMT), "(", expressions.arguments(args), ", null)");
                    default -> helper(Operation.POWER, args);
                };
            }
        }
        if (size != 1) return null;
        return unary(name, args.getFirst());
    }

    private JsCode unary(String name, PythonNode arg) {
        switch (name) {
            case "len" -> { return js(op(Operation.LEN), "(", expressions.lower(arg), ")"); }
            case "abs" -> { return js(op(Operation.ABS), "(", expressions.lower(arg), ")"); }
            case "hash" -> { return js(op(Operation.HASH), "(", expressions.lower(arg), ")"); }
            case "str" -> { return expressions.display(op(Operation.PY_STR), arg); }
            case "float" -> { return js(op(Operation.FLOAT), "(", expressions.lower(arg), ")"); }
            case "bool" -> { return js(op(Operation.TRUTHY), "(", expressions.lower(arg), ")"); }
            case "any", "all" -> {
                return js(op(Operation.QUANTIFY), "(", expressions.lower(arg), ", ", Boolean.toString(name.equals("any")), ")");
            }
            case "ord" -> { return js(op(Operation.ORD), "(", expressions.lower(arg), ")"); }
            case "chr" -> { return js(op(Operation.CHR), "(", expressions.lower(arg), ")"); }
            case "callable" -> { return js("(typeof ", expressions.lower(arg), " === \"function\")"); }
            case "type" -> { return expressions.display(expressions.typeOf(), arg); }
            case "hex", "oct", "bin" -> {
                String prefix = name.equals("hex") ? "0x" : name.equals("oct") ? "0o" : "0b";
                String base = name.equals("hex") ? "16" : name.equals("oct") ? "8" : "2";
                return js("((n) => (n < 0 ? \"-", prefix, "\" : \"", prefix, "\") + ", op(Operation.ABS), "(n).toString(",
                        base, "))(", expressions.lower(arg), ")");
            }
            case "repr" -> { return expressions.display(op(Operation.REPR), arg); }
            case "reversed" -> {
                runtime.need(Helper.ITER);
                return js("__nekoReversed(", expressions.lower(arg), ")");
            }
            case "iter" -> { return js("(", op(Operation.ITER), "(", expressions.lower(arg), ")[Symbol.iterator]())"); }
            default -> { return null; }
        }
    }

    private JsCode options(Map<String, PythonNode> options) {
        var entries = new ArrayList<JsCode>();
        options.forEach((name, value) -> entries.add(js(name, ": ", expressions.lower(value))));
        return js("{", expressions.join(entries, ", "), "}");
    }
}
