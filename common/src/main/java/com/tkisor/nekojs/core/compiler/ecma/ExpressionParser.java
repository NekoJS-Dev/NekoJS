package com.tkisor.nekojs.core.compiler.ecma;

import com.tkisor.nekojs.core.compiler.NekoCompileException;
import com.tkisor.nekojs.core.types.TypeRef;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static com.tkisor.nekojs.core.compiler.ecma.Syntax.*;

/// Precedence climbing over the authored expression. Unchanged operators, parentheses, receivers,
/// control flow and short-circuit boundaries are copied from the parsed source region.
final class ExpressionParser {
    private static final Set<String> PREFIX = Set.of("!", "~", "+", "-", "++", "--", "typeof",
            "void", "delete", "await", "new");
    private final EcmaParser p;
    private final EcmaScanner in;
    private final Syntax tree;
    private final boolean typed;
    private boolean noIn;

    ExpressionParser(EcmaParser parser) {
        p = parser;
        in = p.in;
        typed = p.typed;
        tree = p.tree;
    }

    Value expression() { return parse(1); }
    Value assignment() { return parse(2); }
    Value heritage() { return parse(16); }

    Value forInitializer() {
        boolean previous = noIn;
        noIn = true;
        try { return expression(); }
        finally { noIn = previous; }
    }

    private int precedence(String op) {
        return switch (op) {
            case "," -> 1;
            case "=", "+=", "-=", "*=", "/=", "%=", "&&=", "||=", "??=", "&=", "|=", "^=",
                    "**=", "<<=", ">>=", ">>>=" -> 2;
            case "?" -> 3;
            case "||", "??" -> 4;
            case "&&" -> 5;
            case "|" -> 6;
            case "^" -> 7;
            case "&" -> 8;
            case "==", "!=", "===", "!==" -> 9;
            case "in" -> noIn ? 0 : 10;
            case "instanceof", "<", ">", "<=", ">=" -> 10;
            case "as", "satisfies" -> typed && !in.peek().newline() ? 10 : 0;
            case "<<", ">>", ">>>" -> 11;
            case "+", "-" -> 12;
            case "*", "/", "%" -> 13;
            case "**" -> 14;
            default -> 0;
        };
    }

    private Value parse(int minimum) {
        p.enter();
        try {
            int at = in.start();
            Value left = primary();
            while (true) {
                var token = in.peek();
                String op = token.text();
                if (op.equals(".") || op.equals("?.")) {
                    in.take();
                    if (op.equals("?.") && (in.is("(") || in.is("[") || typed && in.is("<"))) continue;
                    in.eat("#");
                    var key = in.name();
                    if (left instanceof Reference ref) {
                        if (ref.name().equals("module") && key.is("exports") || ref.name().equals("exports")) {
                            p.commonJs.add(ref);
                        }
                        left = new Member(at, ref, key.text(), key.start(), op.equals(".") ? key.end() : -1);
                    } else left = new Unknown(at);
                    continue;
                }
                if (in.eat("[")) {
                    if (left instanceof Reference ref && (ref.name().equals("exports")
                            || ref.name().equals("module") && in.peek().string()
                            && "exports".equals(Literals.string(in.peek())) && in.next().is("]"))) {
                        p.commonJs.add(ref);
                    }
                    expression();
                    in.require("]");
                    left = new Unknown(at);
                    continue;
                }
                if (typed && in.is("<")) {
                    int mark = in.pos();
                    List<TypeRef> args = typeArguments();
                    if (args != null) {
                        if (left instanceof Member m && m.name().equals("of") && m.directEnd() == mark && in.is("(")) {
                            if (in.next().is(")")) {
                                int end = in.pos();
                                in.take();
                                in.take();
                                p.schemaCall(m, args, token.start(), end);
                                left = new Invocation(at, left);
                                continue;
                            }
                        }
                        tree.erase(token.start(), in.pos());
                        continue;
                    }
                    in.reset(mark);
                }
                if (in.is("(")) {
                    if (typed && left instanceof Member m && m.name().equals("of")) p.invalidSchemaCalls.add(m);
                    var args = arguments();
                    if (left instanceof Reference ref) {
                        if (ref.name().equals("super")) p.scope.functionScope().superCalls++;
                        if (p.checks != null) p.checks.call(ref, args);
                    }
                    left = new Invocation(at, left);
                    continue;
                }
                if (in.eat("`")) {
                    template();
                    left = new Unknown(at);
                    continue;
                }
                if (typed && !token.newline() && in.eat("!")) {
                    tree.erase(token.start(), in.pos());
                    continue;
                }
                if ((op.equals("++") || op.equals("--")) && !token.newline()) {
                    in.take();
                    left = new Unknown(at);
                    continue;
                }
                int level = precedence(op);
                if (level < minimum) return left;
                in.take();
                if (op.equals("as") || op.equals("satisfies")) {
                    var target = p.types.type();
                    tree.erase(token.start(), in.pos());
                    if (op.equals("as")) left = new Unknown(at);
                    else p.expect(target, left);
                    continue;
                }
                if (op.equals("?")) {
                    assignment();
                    in.require(":");
                    assignment();
                } else {
                    Value right = parse(level == 2 || level == 14 ? level : level + 1);
                    if (op.equals("=") && left instanceof Reference ref && p.checks != null) {
                        p.checks.assign(ref, right);
                    }
                    if (p.scope.enumConstants != null) {
                        left = p.scope.enumConstants.binary(at, op, left, right);
                        continue;
                    }
                }
                left = new Unknown(at);
            }
        } finally { p.leave(); }
    }

    private List<TypeRef> typeArguments() {
        try {
            var args = p.types.arguments();
            var after = in.peek();
            if (after.newline() || switch (after.text()) {
                case "(", "`", ".", "?.", ")", "]", "}", "{", ";", ",", "", ":", "?", "!",
                        "as", "satisfies", "&&", "||", "??", "implements" -> true;
                default -> false;
            }) return args;
        } catch (NekoCompileException ignored) {
            // Only the type cursor has advanced. The caller restores the value grammar.
        }
        return null;
    }

    private Value primary() {
        var token = in.peek();
        int at = token.start();
        String op = token.text();
        if (op.equals("async") && !in.next().newline() && in.next().is("function")) {
            in.take();
            p.function(false, true, false);
        } else if ((op.equals("(") || op.equals("async") || typed && op.equals("<")
                || token.name() && in.next().is("=>")) && arrowAhead()) {
            return p.arrow();
        } else if (in.eat("(")) {
            boolean old = noIn;
            noIn = false;
            Value value = expression();
            noIn = old;
            in.require(")");
            return value;
        } else if (op.equals("<") && p.tags) {
            p.jsx.element();
        } else if (typed && in.eat("<")) {
            p.types.type();
            in.closeAngle();
            tree.erase(at, in.pos());
            parse(15);
        } else if (in.eat("[")) {
            List<Value> values = new ArrayList<>();
            while (!in.eat("]")) {
                if (in.eat(",")) { values.add(new Unknown(in.pos())); continue; }
                boolean spread = in.eat("...");
                Value item = assignment();
                values.add(spread ? new Unknown(item.at()) : item);
                if (!in.eat(",")) { in.require("]"); break; }
            }
            return new Elements(at, values);
        } else if (in.eat("{")) {
            return object(at);
        } else if (in.eat("`")) {
            template();
        } else if (op.equals("/") || op.equals("/=")) {
            in.regexp();
        } else if (op.equals("function")) {
            p.function(false, false, false);
        } else if (op.equals("class")) {
            p.classValue(false, false);
        } else if (op.equals("new") && in.next().is(".")) {
            in.take();
        } else if (PREFIX.contains(op)) {
            in.take();
            Value operand = parse(15);
            if (op.equals("-") && operand instanceof Scalar scalar && scalar.value() instanceof Double n) {
                return new Scalar(at, -n);
            }
            if (p.scope.enumConstants != null) return p.scope.enumConstants.unary(at, op, operand);
        } else if (in.eat("yield")) {
            if (!in.peek().newline() && !endOfExpression()) {
                in.eat("*");
                assignment();
            }
        } else if (token.kind() == EcmaScanner.Kind.NUMBER) {
            Double number = Literals.number(in.take().text());
            if (number != null) return new Scalar(at, number);
        } else if (token.string()) {
            String s = Literals.string(in.take());
            if (s != null) return new Scalar(at, s);
        } else if (in.eat("true")) return new Scalar(at, true);
        else if (in.eat("false")) return new Scalar(at, false);
        else if (in.eat("null")) return new Scalar(at, null);
        else if (in.eat("#")) in.name();
        else if (token.name()) {
            in.take();
            if (op.equals("import") && in.is(".")) p.moduleAt(at);
            return p.reference(token, false);
        } else throw in.error("Expected an expression");
        return new Unknown(at);
    }

    private boolean endOfExpression() {
        return in.done() || in.is(")") || in.is(";") || in.is("}") || in.is("]") || in.is(",");
    }

    private void template() {
        while (in.templateSegment()) {
            expression();
            in.require("}");
        }
    }

    private List<Value> arguments() {
        in.require("(");
        var args = new ArrayList<Value>();
        boolean spread = false;
        while (!in.eat(")")) {
            spread |= in.eat("...");
            Value value = assignment();
            if (!spread) args.add(value);
            if (!in.eat(",")) { in.require(")"); break; }
        }
        return args;
    }

    private Fields object(int at) {
        var entries = new ArrayList<Property>();
        while (!in.eat("}")) {
            if (in.eat("...")) entries.add(new Property(null, assignment()));
            else {
                boolean async = in.is("async") && p.memberFollows();
                if (async || (in.is("get") || in.is("set")) && p.memberFollows()) in.take();
                boolean generator = in.eat("*");
                var key = p.propertyName();
                String name = key == null ? null : Literals.string(key);
                Value value;
                if (in.eat(":")) value = assignment();
                else if (in.is("(") || typed && in.is("<")) {
                    p.method(false, false, async || generator, in.start(), tree.mark());
                    value = new Unknown(at);
                } else {
                    if (key == null || !key.name()) throw in.error("Expected a property value");
                    value = p.reference(key, true);
                    if (in.eat("=")) assignment();
                }
                entries.add(new Property(name, value));
            }
            if (!in.eat(",")) { in.require("}"); break; }
        }
        return new Fields(at, entries);
    }

    /// Probe only the head. No value bindings, diagnostics, imports or output nodes are committed.
    private boolean arrowAhead() {
        int mark = in.pos();
        try {
            if (in.is("async") && !in.next().is("=>")) {
                in.take();
                if (in.peek().newline()) return false;
            }
            if (typed && in.is("<")) p.types.parameters();
            if (in.peek().name()) in.take();
            else if (in.is("(")) {
                var first = in.next();
                if (!first.name() && !first.is(")") && !first.is("{") && !first.is("[")
                        && !first.is("...")) return false;
                return p.arrowParameters();
            } else return false;
            return in.is("=>") && !in.peek().newline();
        } catch (NekoCompileException ignored) {
            return false;
        } finally { in.reset(mark); }
    }
}
