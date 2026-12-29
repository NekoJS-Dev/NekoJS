package com.tkisor.nekojs.core.compiler.ecma;

import com.tkisor.nekojs.api.compiler.NekoCompileException;
import com.tkisor.nekojs.core.compiler.js.JsCode;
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

    ExpressionParser(EcmaParser parser) {
        p = parser;
        in = p.in;
        typed = p.typed;
        tree = p.tree;
    }

    Value expression() { return parse(1); }
    Value assignment() { return parse(2); }
    Value heritage() { return parse(16); }

    Value forInitializer() { return parse(1, true); }
    Value assignment(boolean noIn) { return parse(2, noIn); }

    void decorator() {
        if (in.eat("(")) {
            expression();
            in.require(")");
        } else {
            if (!in.peek().name()) throw in.error("Expected a decorator expression");
            p.reference(in.take(), false);
        }
        while (true) {
            if (in.eat(".")) in.name();
            else if (in.is("<")) {
                int start = in.start();
                p.types.arguments();
                tree.erase(start, in.pos());
                arguments();
            } else if (in.is("(")) arguments();
            else break;
        }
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
            case "in", "instanceof", "<", ">", "<=", ">=" -> 10;
            case "as", "satisfies" -> typed && !in.peek().newline() ? 10 : 0;
            case "<<", ">>", ">>>" -> 11;
            case "+", "-" -> 12;
            case "*", "/", "%" -> 13;
            case "**" -> 14;
            default -> 0;
        };
    }

    private Value parse(int minimum) { return parse(minimum, false); }

    /// The NoIn grammar applies only to the enclosing initializer, including the
    /// alternative of a conditional. Nested expression containers re-enable in.
    private Value parse(int minimum, boolean noIn) {
        p.enter();
        try {
            int at = in.start();
            int operandMark = tree.mark();
            boolean unary = PREFIX.contains(in.peek().text()) && !in.is("new");
            int binding = 16;
            Value left = primary(noIn);
            List<TypeRef> callTypes = List.of();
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
                        p.declarations.access(ref, key.text(), operandMark, at);
                        left = new Member(at, ref, key.text(), key.start(), op.equals(".") ? key.end() : -1);
                    } else if (p.api != null && left instanceof Member member
                            && member.receiver().name().equals("module") && member.name().equals("exports")) {
                        left = new ExportProperty(at, member.receiver(), key.text());
                    } else left = new Unknown(at);
                    continue;
                }
                if (in.eat("[")) {
                    if (left instanceof Reference ref && (ref.name().equals("exports")
                            || ref.name().equals("module") && in.peek().string()
                            && "exports".equals(Literals.string(in.peek())) && in.next().is("]"))) {
                        p.commonJs.add(ref);
                    }
                    Value index = expression();
                    in.require("]");
                    if (index instanceof Scalar literal && literal.value() instanceof String key
                            && left instanceof Reference ref) p.declarations.access(ref, key, operandMark, at);
                    if (p.api != null && index instanceof Scalar literal && literal.value() instanceof String key
                            && left instanceof Reference ref) {
                        left = new Member(at, ref, key, literal.at(), -1);
                    } else if (p.api != null && index instanceof Scalar literal && literal.value() instanceof String key
                            && left instanceof Member member && member.receiver().name().equals("module")
                            && member.name().equals("exports")) {
                        left = new ExportProperty(at, member.receiver(), key);
                    } else left = new Unknown(at);
                    continue;
                }
                if (typed && in.is("<")) {
                    int mark = in.pos();
                    List<TypeRef> args = typeArguments();
                    if (args != null) {
                        if (in.is("(")) callTypes = args;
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
                    if (left instanceof Reference ref && ref.name().equals("super")) p.scope.functionScope().superCalls++;
                    if (p.checks != null) p.checks.call(left, callTypes, args.prefix(), args.spread());
                    left = p.api == null ? new Invocation(at, left) : p.api.invocation(at, left, args.prefix());
                    continue;
                }
                if (in.eat("`")) {
                    template(token.start());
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
                int level = noIn && token.is("in") ? 0 : precedence(op);
                if (level < minimum) return left;
                in.take();
                if (op.equals("as") || op.equals("satisfies")) {
                    var target = p.types.type();
                    int following = precedence(in.peek().text());
                    if (following > binding || following == 14 && (binding == 14 || unary)) {
                        var operand = tree.region(operandMark, at, token.start());
                        tree.replace(at, token.start(), JsCode.compose(at, "(", operand, ")"));
                        binding = 16;
                        unary = false;
                    }
                    tree.erase(token.start(), in.pos());
                    if (op.equals("as")) {
                        if (p.api == null) left = new Unknown(at);
                        else if (!(target instanceof TypeRef.Named name && name.name().equals("const"))) {
                            left = new Typed(at, p.scope, target);
                        }
                    }
                    else p.expect(target, left);
                    continue;
                }
                binding = level;
                unary = false;
                if (op.equals("?")) {
                    assignment();
                    in.require(":");
                    assignment(noIn);
                } else {
                    Value right = parse(level == 2 || level == 14 ? level : level + 1, noIn);
                    if (p.checks != null && level == 9) {
                        TypeOf type = left instanceof TypeOf l ? l : right instanceof TypeOf r ? r : null;
                        var other = left == type ? right : left;
                        if (type != null && other instanceof Scalar s && s.value() instanceof String kind
                                && LocalTypes.primitive(kind)) {
                            left = new Guard(at, type.target(), kind, op.startsWith("="));
                            continue;
                        }
                    }
                    if (level == 2 && p.checks != null) {
                        if (left instanceof Reference ref) p.checks.assign(ref, op.equals("=") ? right : null);
                        if (left instanceof Member member) p.checks.assign(member.receiver(), null);
                    }
                    if (p.api != null && op.equals("=")) {
                        p.api.assignment(p.scope, left, right);
                        left = right;
                        continue;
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
            // A unary operator can start the right side of a comparison. In particular,
            // a < b > !(x) is not an instantiation followed by a non-null assertion.
            boolean follows = switch (after.text()) {
                case "+", "-", "<", ">", ">>", ">>>" -> false;
                case "(", "`", ".", "?.", ")", "]", "}", "{", ";", ",", "", ":", "?", "implements" -> true;
                case "=" -> after.start() > in.pos();
                default -> after.newline() || precedence(after.text()) > 0;
            };
            if (follows) return args;
        } catch (NekoCompileException ignored) {
            // Only the type cursor has advanced. The caller restores the value grammar.
        }
        return null;
    }

    private Value primary(boolean noIn) {
        var token = in.peek();
        int at = token.start();
        String op = token.text();
        if (op.equals("async") && !in.next().newline() && in.next().is("function")) {
            in.take();
            var function = p.function(false, true, false);
            if (p.api != null) return function.value();
        } else if ((op.equals("(") || op.equals("async") || typed && op.equals("<")
                || token.name() && in.next().is("=>")) && arrowAhead()) {
            return p.arrow(noIn);
        } else if (in.eat("(")) {
            Value value = expression();
            in.require(")");
            return value;
        } else if (op.equals("<") && p.tags) {
            p.jsx.element();
        } else if (typed && in.eat("<")) {
            TypeRef target = p.types.type();
            in.closeAngle();
            tree.replace(at, in.pos(), new JsCode.Text("(", at));
            Value operand = parse(15, noIn);
            tree.insert(in.pos(), ")");
            if (p.api != null) {
                if (target instanceof TypeRef.Named name && name.name().equals("const")) return operand;
                return new Typed(at, p.scope, target);
            }
        } else if (in.eat("[")) {
            List<Value> values = new ArrayList<>();
            while (!in.eat("]")) {
                if (in.eat(",")) { values.add(new Unknown(in.pos())); continue; }
                boolean spread = in.eat("...");
                Value item = assignment();
                values.add(spread ? new Spread(item.at()) : item);
                if (!in.eat(",")) { in.require("]"); break; }
            }
            return new Elements(at, values);
        } else if (in.eat("{")) {
            return object(at);
        } else if (in.eat("`")) {
            return template(at);
        } else if (op.equals("/") || op.equals("/=")) {
            in.regexp();
        } else if (op.equals("function")) {
            var function = p.function(false, false, false);
            if (p.api != null) return function.value();
        } else if (op.equals("class") || typed && op.equals("@")) {
            int mark = tree.mark();
            var annotations = p.decorators.read();
            if (!in.is("class")) throw p.decorators.unsupported(annotations);
            var result = p.classValue(false, false, false, annotations, mark, at);
            if (result.value() != null) return result.value();
        } else if (op.equals("new") && in.next().is(".")) {
            in.take();
        } else if (PREFIX.contains(op)) {
            in.take();
            Value operand = parse(15);
            if (p.checks != null && op.equals("typeof") && operand instanceof Reference ref) return new TypeOf(at, ref);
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
        return in.done() || in.is(")") || in.is(";") || in.is("}") || in.is("]") || in.is(",") || in.is(":");
    }

    private Value template(int at) {
        var constants = p.scope.enumConstants;
        Value value = constants == null ? new Unknown(at) : new Constant(at, "");
        while (true) {
            int start = in.pos();
            boolean interpolation = in.templateSegment();
            if (constants != null) {
                String text = in.text.substring(start, in.pos() - (interpolation ? 2 : 1));
                String cooked = Literals.templatePart(text);
                value = constants.binary(at, "+", value, new Constant(at, cooked));
            }
            if (!interpolation) return value;
            Value item = expression();
            if (constants != null) value = constants.binary(at, "+", value, item);
            in.require("}");
        }
    }

    private record Arguments(List<Value> prefix, boolean spread) {}

    private Arguments arguments() {
        in.require("(");
        var args = new ArrayList<Value>();
        boolean spread = false;
        while (!in.eat(")")) {
            spread |= in.eat("...");
            Value value = assignment();
            if (!spread) args.add(value);
            if (!in.eat(",")) { in.require(")"); break; }
        }
        return new Arguments(args, spread);
    }

    private Fields object(int at) {
        var entries = new ArrayList<Property>();
        while (!in.eat("}")) {
            if (in.eat("...")) entries.add(new Property(null, assignment()));
            else {
                int start = in.start();
                boolean async = in.is("async") && p.memberFollows();
                boolean getter = in.is("get") && p.memberFollows();
                if (async || (in.is("get") || in.is("set")) && p.memberFollows()) in.take();
                boolean generator = in.eat("*");
                var key = p.propertyName();
                String name = key == null ? null : Literals.string(key);
                Value value;
                if (in.eat(":")) value = assignment();
                else if (in.is("(") || typed && in.is("<")) {
                    var method = p.method(false, false, async, generator, in.start(), tree.mark());
                    value = p.api == null ? new Unknown(at) : new Typed(key == null ? at : key.start(), p.scope,
                            getter ? method.signature().returns() : method.signature(), method.directReturn());
                } else {
                    if (key == null || !key.name()) throw in.error("Expected a property value");
                    value = p.reference(key, true);
                    if (in.eat("=")) assignment();
                }
                if (p.api == null) entries.add(new Property(name, value));
                else if (name != null) entries.add(p.api.property(p.scope, name, start, value));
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
