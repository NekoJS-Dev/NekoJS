package com.tkisor.nekojs.core.compiler.ecma;

import com.tkisor.nekojs.api.compiler.NekoCompileException;
import com.tkisor.nekojs.core.types.TypeRef;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static com.tkisor.nekojs.core.compiler.ecma.EcmaScanner.Kind.NUMBER;
import static com.tkisor.nekojs.core.types.TypeRef.*;

/// Type productions share the value parser's cursor. Opaque types still consume their complete
/// grammar, including nested arrows, mapped members and conditional branches.
final class TypeParser {
    private final EcmaScanner in;
    private int depth;
    private boolean describe;

    TypeParser(EcmaScanner in) { this.in = in; }

    /// Keep callable members while collecting module contracts. Data schemas and local checks
    /// intentionally keep treating callable shapes as opaque.
    void retainSignatures() { describe = true; }

    TypeRef type() { return type(true); }

    private TypeRef type(boolean conditional) {
        enter();
        try {
            int at = in.start();
            in.eat("|");
            TypeRef first = intersection();
            if (in.is("|")) {
                var choices = new ArrayList<TypeRef>();
                choices.add(first);
                while (in.eat("|")) choices.add(intersection());
                first = new Union(at, choices);
            }
            if (conditional && !in.peek().newline() && in.eat("extends")) {
                type(false);
                in.require("?");
                type();
                in.require(":");
                type();
                return new Opaque(at);
            }
            if (!in.peek().newline() && in.eat("is")) {
                type();
                return new Opaque(at);
            }
            return first;
        } finally { depth--; }
    }

    private TypeRef intersection() {
        int at = in.start();
        in.eat("&");
        TypeRef first = postfix();
        if (!in.is("&")) return first;
        var parts = new ArrayList<TypeRef>();
        parts.add(first);
        while (in.eat("&")) parts.add(postfix());
        return new Intersection(at, parts);
    }

    private TypeRef postfix() {
        TypeRef value = atom();
        int dimensions = 0;
        while (!in.peek().newline() && in.eat("[")) {
            if (++dimensions > 96) throw in.error("Type nesting limit exceeded");
            if (in.eat("]")) value = new Array(value.at(), value);
            else {
                type();
                in.require("]");
                value = new Opaque(value.at());
            }
        }
        return value;
    }

    private TypeRef atom() {
        int at = in.start();
        if (in.is("{")) return object();
        if (in.eat("[")) {
            var items = new ArrayList<TypeRef>();
            boolean fixed = true;
            while (!in.is("]")) {
                if (in.eat("...")) fixed = false;
                if (in.peek().name() && (in.next().is(":") || in.next().is("?"))) {
                    int mark = in.pos();
                    in.take();
                    boolean optional = in.eat("?");
                    if (in.eat(":")) fixed &= !optional;
                    else in.reset(mark);
                }
                items.add(type());
                if (in.eat("?")) fixed = false;
                if (!in.eat(",")) break;
            }
            in.require("]");
            return fixed ? new Tuple(at, items) : new Opaque(at);
        }
        if (in.eat("`")) {
            while (in.templateSegment()) { type(); in.require("}"); }
            return new Opaque(at);
        }
        if (in.is("abstract") && in.next().is("new")) in.take();
        boolean constructor = in.is("new") && (in.next().is("<") || in.next().is("(")) && in.eat("new");
        if (in.is("<")) {
            return functionType(at, parameters(), constructor);
        }
        if (in.is("(")) {
            int mark = in.pos();
            balanced("(", ")");
            if (in.is("=>")) {
                if (describe) {
                    in.reset(mark);
                    return functionType(at, List.of(), constructor);
                }
                in.take();
                type();
                return new Opaque(at);
            }
            in.reset(mark);
            in.require("(");
            TypeRef inner = type();
            in.require(")");
            return inner;
        }
        if (in.peek().string()) {
            String value = Literals.string(in.take());
            return value == null ? new Opaque(at) : new Literal(at, value);
        }
        if (in.peek().kind() == NUMBER || in.is("-")) {
            boolean negative = in.eat("-");
            if (in.peek().kind() != NUMBER) throw in.error("Expected a numeric literal");
            Double value = Literals.number(in.take().text());
            return value == null ? new Opaque(at) : new Literal(at, negative ? -value : value);
        }
        if (in.eat("true")) return new Literal(at, true);
        if (in.eat("false")) return new Literal(at, false);
        if (in.eat("null")) return new Literal(at, null);
        if (in.eat("infer")) {
            in.name();
            if (in.eat("extends")) type(false);
            return new Opaque(at);
        }
        if (in.is("readonly") || in.is("keyof") || in.is("typeof") || in.is("unique")
                || in.is("asserts") && !in.next().newline() && in.next().name()) {
            boolean readonly = in.take().is("readonly");
            enter();
            try {
                TypeRef operand = postfix();
                return readonly ? operand : new Opaque(at);
            } finally { depth--; }
        }
        String name = in.name().text();
        if (name.equals("import") && in.is("(")) balanced("(", ")");
        if (in.is(".")) {
            var qualified = new StringBuilder(name);
            while (in.eat(".")) qualified.append('.').append(in.name().text());
            name = qualified.toString();
        }
        List<TypeRef> args = List.of();
        if (in.is("<") && !in.peek().newline()) {
            int mark = in.pos();
            try {
                args = arguments();
            } catch (NekoCompileException e) {
                // A less-than comparison following an assertion belongs to the outer expression.
                in.reset(mark);
            }
        }
        return new Named(at, name, args);
    }

    List<TypeRef> arguments() {
        in.require("<");
        var args = new ArrayList<TypeRef>();
        do {
            args.add(type());
        } while (in.eat(",") && in.ch(in.start()) != '>');
        in.closeAngle();
        return List.copyOf(args);
    }

    List<String> parameters() { return parameters(null); }

    List<String> parameters(java.util.Map<String, TypeRef> defaults) {
        if (!in.eat("<")) return List.of();
        var params = new ArrayList<String>();
        do {
            while ((in.is("const") || in.is("in") || in.is("out")) && in.next().name()) in.take();
            String name = in.name().text();
            params.add(name);
            if (in.eat("extends")) type();
            if (in.eat("=")) {
                TypeRef argument = type();
                if (defaults != null) defaults.put(name, argument);
            }
        } while (in.eat(",") && in.ch(in.start()) != '>');
        in.closeAngle();
        return List.copyOf(params);
    }

    private TypeRef functionType(int at, List<String> generics, boolean constructor) {
        var result = callable(at, generics, true);
        return constructor && result instanceof Callable call
                ? new Shape(at, List.of(), List.of(), List.of(call)) : result;
    }

    private TypeRef callable(int at, List<String> generics, boolean arrow) {
        List<Parameter> params = null;
        int mark = in.pos();
        if (describe) {
            try {
                params = signatureParameters();
            } catch (NekoCompileException unsupported) {
                // A destructured or otherwise unrepresentable signature still has a complete
                // authored type. Preserve it in the source backend without guessing parameters.
                in.reset(mark);
            }
        }
        if (params == null) balanced("(", ")");
        if (arrow) in.require("=>");
        TypeRef result = arrow || in.eat(":") ? type() : new Opaque(at);
        return params == null ? new Opaque(at) : new Callable(at, generics, params, result);
    }

    private List<Parameter> signatureParameters() {
        var params = new ArrayList<Parameter>();
        in.require("(");
        while (!in.eat(")")) {
            boolean variadic = in.eat("...");
            var name = in.name();
            boolean optional = in.eat("?");
            var type = in.eat(":") ? type() : new Opaque(name.start());
            if (!name.is("this")) params.add(new Parameter(name.text(), type, optional, variadic));
            if (!in.eat(",")) { in.require(")"); break; }
        }
        return params;
    }

    TypeRef object() {
        int at = in.require("{").start();
        var fields = new ArrayList<Field>();
        List<Callable> calls = describe ? new ArrayList<>() : List.of();
        List<Callable> constructors = describe ? new ArrayList<>() : List.of();
        boolean closed = true;
        while (!in.eat("}")) {
            if (in.eat(";") || in.eat(",")) continue;
            if ((in.is("+") || in.is("-")) && in.next().is("readonly")) in.take();
            boolean readonly = in.is("readonly") && !in.next().is(":") && !in.next().is("?")
                    && !in.next().is("(") && in.eat("readonly");
            boolean accessor = (in.is("get") || in.is("set"))
                    && (in.next().name() || in.next().string() || in.next().is("[") || in.next().kind() == NUMBER);
            boolean getter = accessor && in.is("get");
            if (accessor) in.take();
            int member = in.start();
            String name = null;
            boolean computed = in.is("[");
            boolean constructor = in.is("new") && (in.next().is("(") || in.next().is("<"));
            if (computed) balanced("[", "]");
            else if (in.peek().name() || in.peek().string() || in.peek().kind() == NUMBER) {
                name = Literals.string(in.take());
            }
            if (in.is("+") || in.is("-")) in.take();
            boolean optional = in.eat("?");
            var generic = parameters();
            if (in.is("(")) {
                var method = callable(member, generic, false);
                closed = false;
                // Computed symbols have no static string name and are not call signatures.
                if (!computed && (constructor || name == null)) {
                    if (method instanceof Callable signature) (constructor ? constructors : calls).add(signature);
                } else if (describe && !computed) {
                    if (getter && method instanceof Callable c) method = c.returns();
                    fields.add(new Field(member, name, method, optional, getter || readonly));
                }
            } else if (in.eat(":")) {
                TypeRef t = type();
                if (name == null) closed = false;
                else fields.add(new Field(member, name, t, optional, readonly));
            } else if (name != null) closed = false;
            else throw in.error("Expected a type member");
            if (!in.is("}") && !in.is(",") && !in.is(";") && !in.peek().newline()) {
                throw in.error("Expected a type member separator");
            }
        }
        return closed || describe && (!fields.isEmpty() || !calls.isEmpty() || !constructors.isEmpty())
                ? new Shape(at, fields, calls, constructors) : new Opaque(at);
    }

    private void enter() {
        if (depth >= 96) throw in.error("Type nesting limit exceeded");
        depth++;
    }

    /// Signature-only and ambient regions cannot contain runtime expressions.
    void balanced(String open, String close) {
        balanced(open, close, null);
    }

    /// Ambient namespace bodies are kept verbatim. Follow their type names even
    /// when no portable signature in the module refers to the same definitions.
    void balanced(String open, String close, Set<String> references) {
        in.require(open);
        enter();
        try {
            boolean member = false;
            while (!in.eat(close)) {
                var token = in.peek();
                if (in.is("(")) balanced("(", ")", references);
                else if (in.is("{")) balanced("{", "}", references);
                else if (in.is("[")) balanced("[", "]", references);
                else if (in.eat("`")) {
                    while (in.templateSegment()) { type(); in.require("}"); }
                } else if (in.done() || in.is("}") || in.is("]") || in.is(")")) {
                    throw in.error("Expected '" + close + "'");
                } else {
                    in.take();
                    if (references != null && token.name() && !member && !in.is(":")) references.add(token.text());
                }
                member = token.is(".");
            }
        } finally { depth--; }
    }
}
