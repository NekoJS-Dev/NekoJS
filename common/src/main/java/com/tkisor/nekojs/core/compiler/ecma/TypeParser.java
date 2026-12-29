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
            int required = 0;
            TypeRef rest = null;
            boolean supported = true;
            while (!in.is("]")) {
                boolean variadic = in.eat("...");
                boolean optional = false;
                if (in.peek().name() && (in.next().is(":") || in.next().is("?"))) {
                    int mark = in.pos();
                    in.take();
                    boolean marked = in.eat("?");
                    if (in.eat(":")) optional = marked;
                    else in.reset(mark);
                }
                TypeRef item = type();
                optional |= in.eat("?");
                if (rest != null) supported = false;
                if (variadic) {
                    if (optional) supported = false;
                    rest = item;
                } else {
                    if (!optional && required != items.size()) supported = false;
                    if (!optional) required++;
                    items.add(item);
                }
                if (!in.eat(",")) break;
            }
            in.require("]");
            return supported ? new Tuple(at, items, required, rest) : new Opaque(at);
        }
        if (in.eat("`")) {
            var parts = new ArrayList<TypeRef>();
            while (true) {
                int start = in.pos();
                boolean interpolation = in.templateSegment();
                String value = Literals.templatePart(in.text.substring(start, in.pos() - (interpolation ? 2 : 1)));
                parts.add(value == null ? new Opaque(start) : new Literal(start, value));
                if (!interpolation) return parts.size() == 1 ? parts.getFirst() : new Template(at, parts);
                parts.add(type());
                in.require("}");
            }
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
        return parameters(defaults, null);
    }

    List<String> parameters(java.util.Map<String, TypeRef> defaults, java.util.Map<String, TypeRef> constraints) {
        if (!in.eat("<")) return List.of();
        var params = new ArrayList<String>();
        do {
            while ((in.is("const") || in.is("in") || in.is("out")) && in.next().name()) in.take();
            String name = in.name().text();
            params.add(name);
            if (in.eat("extends")) {
                TypeRef constraint = type();
                if (constraints != null) constraints.put(name, constraint);
            }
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
        TypeRef mapping = null;
        int members = 0;
        while (!in.eat("}")) {
            if (in.eat(";") || in.eat(",")) continue;
            members++;
            boolean removeReadonly = in.is("-");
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
            Index index = computed && members == 1 && !describe ? index() : null;
            boolean constructor = in.is("new") && (in.next().is("(") || in.next().is("<"));
            if (computed) {
                if (index == null) balanced("[", "]");
            } else if (in.peek().name() || in.peek().string() || in.peek().kind() == NUMBER) {
                name = Literals.string(in.take());
            }
            boolean required = in.is("-");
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
                int valueStart = in.start();
                TypeRef t = type();
                if (index != null) {
                    if (index.source != null && identityAccess(index, valueStart)) {
                        mapping = new Named(at, index.source, List.of());
                        if (optional) mapping = new Named(at, required ? "#Required" : "#Partial", List.of(mapping));
                    } else if (index.keys != null && (!index.mapped || independent(t, index.parameter))) {
                        mapping = new Named(at, "#index", List.of(index.keys, t));
                        if (optional && !required) mapping = new Named(at, "#Partial", List.of(mapping));
                    }
                    if (mapping != null && readonly && !removeReadonly) mapping = new Named(at, "#Readonly", List.of(mapping));
                }
                if (name == null) closed = false;
                else fields.add(new Field(member, name, t, optional, readonly));
            } else if (name != null) closed = false;
            else throw in.error("Expected a type member");
            if (!in.is("}") && !in.is(",") && !in.is(";") && !in.peek().newline()) {
                throw in.error("Expected a type member separator");
            }
        }
        if (mapping != null && members == 1) return mapping;
        return closed || describe && (!fields.isEmpty() || !calls.isEmpty() || !constructors.isEmpty())
                ? new Shape(at, fields, calls, constructors) : new Opaque(at);
    }

    private record Index(String parameter, TypeRef keys, String source, boolean mapped) {}

    /// A single index signature or finite mapping has no extra fields to intersect.
    /// Remapping, conditional keys and dependent values remain opaque.
    private Index index() {
        if (!in.next().name()) return null;
        int mark = in.pos();
        in.take();
        String parameter = in.take().text();
        boolean mapped = in.eat("in");
        if (mapped && in.eat("keyof")) {
            if (in.peek().name() && in.next().is("]")) {
                String owner = in.take().text();
                in.take();
                return new Index(parameter, null, owner, true);
            }
        } else if (mapped || in.eat(":")) {
            try {
                TypeRef keys = type();
                if (in.eat("]")) return new Index(parameter, keys, null, mapped);
            } catch (NekoCompileException ignored) {
                // A computed member may have a different expression grammar.
            }
        }
        in.reset(mark);
        return null;
    }

    private boolean identityAccess(Index index, int valueStart) {
        int end = in.pos();
        in.reset(valueStart);
        boolean matches = in.eat(index.source) && in.eat("[") && in.eat(index.parameter) && in.eat("]") && in.pos() == end;
        in.reset(end);
        return matches;
    }

    private boolean independent(TypeRef value, String parameter) {
        return value instanceof Literal || value instanceof Named n && n.arguments().isEmpty()
                && !n.name().equals(parameter) && !n.name().startsWith(parameter + ".");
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
                } else if (in.is("@")) {
                    throw in.error("Decorators are not supported in type declarations");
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
