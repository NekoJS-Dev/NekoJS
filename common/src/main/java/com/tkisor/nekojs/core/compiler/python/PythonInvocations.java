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

/// Resolves built-ins only after lexical binding. External calls keep the JS
/// receiver and use positional arguments. A local signature may opt into a
/// private trailing carrier for Python keywords.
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
        if (call.func() instanceof Attribute attr && attr.obj() instanceof Call sup
                && sup.func() instanceof Name name && "super".equals(name.id())
                && !bindings.isBound(name) && sup.args().isEmpty()) {
            if (named) throw error("Python super() only accepts positional arguments");
            String method = "__init__".equals(attr.attr()) ? "super" : "super." + attr.attr();
            return js(method, "(", expressions.arguments(args), ")");
        }
        if (call.func() instanceof Name name && !bindings.isBound(name)) {
            if (named) {
                Set<String> allowed = switch (name.id()) {
                    case "sorted" -> Set.of("key", "reverse");
                    case "min", "max" -> Set.of("key");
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
        if (named) bindings.calls.validate(call, this::error);
        String prefix = construct ? "new " : "";
        JsCode func = expressions.lower(call.func());
        if (!prefix.isEmpty() && call.func() instanceof Name name && bindings.receiver(name) != null) {
            func = js("(", func, ")");
        }
        JsCode positional = expressions.arguments(args);
        if (!named) return js(prefix, func, "(", positional, ")");
        return js(prefix, func, "(", positional, args.isEmpty() ? "" : ", ", carrier(call.args()), ")");
    }

    private JsCode carrier(List<PythonNode> arguments) {
        runtime.need(Helper.KEYWORDS);
        var parts = new ArrayList<JsCode>();
        for (var argument : arguments) {
            if (argument instanceof Kwarg kw) {
                parts.add(js("{[", string(kw.name()), "]: ", expressions.lower(kw.value()), "}"));
            } else if (argument instanceof Starred spread && spread.dictSpread()) {
                parts.add(expressions.lower(spread.value()));
            }
        }
        return js("__nekoKeywords(", expressions.join(parts, ", "), ")");
    }

    private JsCode method(Attribute attr, List<PythonNode> args) {
        JsCode receiver = expressions.receiver(attr.obj());
        JsCode values = expressions.arguments(args);
        var method = PythonMethods.find(attr.attr());
        if (method == null || bindings.isNamespace(attr.obj()) || bindings.calls.owner(attr.obj()) != null) {
            String member = bindings.calls.bindsMethod(attr) ? PythonLowerer.jsMethodName(attr.attr()) : attr.attr();
            return js(receiver, ".", member, "(", values, ")");
        }
        if (args.size() < method.min || args.size() > method.max) {
            if (method == PythonMethods.REPLACE || method == PythonMethods.COUNT || method == PythonMethods.SPLIT
                    || method == PythonMethods.GET && args.isEmpty()) {
                throw error("Python method '" + attr.attr() + "' expects " + method.min + " to " + method.max + " arguments");
            }
            return js(receiver, ".", attr.attr(), "(", values, ")");
        }
        return js("__nekoMethod(", receiver, ", ", string(method.key), ", ", runtime.fallback(method), ")(", values, ")");
    }

    private JsCode helper(Operation operation, List<PythonNode> args) {
        return js(op(operation), "(", expressions.arguments(args), ")");
    }

    private JsCode builtin(String name, List<PythonNode> args, Map<String, PythonNode> kw) {
        int size = args.size();
        switch (name) {
            case "print" -> {
                JsCode values = expressions.arguments(args);
                if (kw.containsKey("end")) {
                    // The console supplies the line ending. Still evaluate all options in source order.
                    return js("((values, options) => console.log(values.map(", op(Operation.PY_STR),
                            ").join(options.sep ?? ' ')))([", values, "], ", options(kw), ")");
                }
                JsCode sep = kw.containsKey("sep") ? expressions.lower(kw.get("sep")) : js("\" \"");
                return js("console.log([", values, "].map(", op(Operation.PY_STR), ").join(", sep, "))");
            }
            case "sorted" -> {
                if (size != 1) throw error("python sorted() requires one positional argument");
                return js(op(Operation.SORT), "(", expressions.lower(args.getFirst()), ", ", options(kw), ")");
            }
            case "min", "max" -> {
                if (size == 0) throw error("python " + name + "() needs an argument");
                JsCode values = size == 1 ? expressions.lower(args.getFirst()) : js("[", expressions.arguments(args), "]");
                JsCode key = kw.containsKey("key") ? expressions.lower(kw.get("key")) : js("null");
                return js(op(Operation.EXTREME), "(", values, ", ", Boolean.toString(name.equals("max")), ", ", key, ")");
            }
            case "range" -> { return helper(Operation.RANGE, args); }
            case "zip" -> { return helper(Operation.ZIP, args); }
            case "int" -> {
                if (size > 2) throw error("Python int() expects at most two arguments");
                return size == 0 ? js("0") : helper(Operation.INT, args);
            }
            case "list", "tuple", "set", "frozenset" -> {
                if (size > 1) throw error("Python " + name + "() accepts at most one argument");
                boolean set = name.equals("set") || name.equals("frozenset");
                if (size == 0) return js(set ? "new Set()" : "[]");
                JsCode values = helper(Operation.ITER, args);
                return set ? js("new Set(", values, ")") : js("[...", values, "]");
            }
            case "dict" -> {
                if (size > 1) throw error("Python dict() accepts at most one positional argument");
                return size == 0 ? js("({})") : helper(Operation.DICT, args);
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
                if (size != 2) throw error("Python " + name + "() expects two arguments");
                return helper(name.equals("map") ? Operation.MAP : Operation.FILTER, args);
            }
            case "getattr", "hasattr", "setattr", "delattr" -> {
                if (size == 3 && name.equals("getattr")) {
                    return js("((o, k, d) => { const v = o[k]; return v === undefined ? d : v; })(",
                            expressions.arguments(args), ")");
                }
                if (size != (name.equals("setattr") ? 3 : 2)) throw error("Invalid arguments to " + name + "()");
                JsCode member = js(expressions.receiver(args.getFirst()), "[", expressions.lower(args.get(1)), "]");
                return switch (name) {
                    case "getattr" -> member;
                    case "setattr" -> js("(", member, " = ", expressions.lower(args.get(2)), ", null)");
                    case "delattr" -> js("(delete ", member, ", null)");
                    default -> js("(", member, " !== undefined)");
                };
            }
            case "isinstance", "divmod", "format", "pow" -> {
                if (size != 2) throw error("Python " + name + "() expects two arguments");
                return switch (name) {
                    case "isinstance" -> expressions.instanceOf(args.get(1), expressions.lower(args.getFirst()));
                    case "divmod" -> js("((a, b) => [", op(Operation.FLOOR_DIV), "(a, b), ", op(Operation.MOD),
                            "(a, b)])(", expressions.arguments(args), ")");
                    case "format" -> js(op(Operation.FMT), "(", expressions.arguments(args), ", null)");
                    default -> js("Math.pow(", expressions.arguments(args), ")");
                };
            }
        }
        if (size != 1) return null;
        return unary(name, args.getFirst());
    }

    private JsCode unary(String name, PythonNode arg) {
        switch (name) {
            case "len" -> { return js(op(Operation.LEN), "(", expressions.lower(arg), ")"); }
            case "abs" -> { return js("Math.abs(", expressions.lower(arg), ")"); }
            case "str" -> { return js(op(Operation.PY_STR), "(", expressions.lower(arg), ")"); }
            case "float" -> { return js("Number(", expressions.lower(arg), ")"); }
            case "bool" -> { return js(op(Operation.TRUTHY), "(", expressions.lower(arg), ")"); }
            case "any", "all" -> {
                return js(op(Operation.QUANTIFY), "(", expressions.lower(arg), ", ", Boolean.toString(name.equals("any")), ")");
            }
            case "ord" -> { return js("(", expressions.lower(arg), ").codePointAt(0)"); }
            case "chr" -> { return js("String.fromCodePoint(", expressions.lower(arg), ")"); }
            case "callable" -> { return js("(typeof ", expressions.lower(arg), " === \"function\")"); }
            case "type" -> { return js("(", expressions.lower(arg), ").constructor"); }
            case "hex", "oct", "bin" -> {
                String prefix = name.equals("hex") ? "0x" : name.equals("oct") ? "0o" : "0b";
                String base = name.equals("hex") ? "16" : name.equals("oct") ? "8" : "2";
                return js("((n) => (n < 0 ? \"-", prefix, "\" : \"", prefix, "\") + Math.abs(Math.trunc(n)).toString(",
                        base, "))(", expressions.lower(arg), ")");
            }
            case "repr" -> { return js("JSON.stringify(", expressions.lower(arg), ")"); }
            case "reversed" -> { return js("[...", op(Operation.ITER), "(", expressions.lower(arg), ")].reverse()"); }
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
