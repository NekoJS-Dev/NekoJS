package com.tkisor.nekojs.core.compiler.ecma;

import com.tkisor.nekojs.core.compiler.MappedWriter;
import com.tkisor.nekojs.core.compiler.js.JsCode;
import com.tkisor.nekojs.core.types.TypeRef;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.StringJoiner;
import java.util.regex.Pattern;

import static com.tkisor.nekojs.core.compiler.ecma.Syntax.*;
import static com.tkisor.nekojs.core.compiler.js.JsCode.*;

/// Tag, text and quoted modes consume raw characters. Braces re-enter the same expression parser,
/// including its scopes, syntax tree and type context.
final class JsxParser {
    private static final Pattern LINE_BREAK = Pattern.compile("\\r\\n?|\\n");
    private static final Pattern ENTITY = Pattern.compile("&([A-Za-z][A-Za-z0-9]*+|#[0-9]++|#[xX][a-fA-F0-9]++);");
    private enum Helper { jsx, jsxs, Fragment, orderedElement }
    private record Item(int at, JsCode code, Value value, boolean spread) {}
    private record Attribute(int at, String name, Item item) {}
    private final EcmaParser p;
    private final EcmaScanner in;
    final JsxPragmas pragmas;
    private final Set<Scope> classicScopes = new HashSet<>();
    private String classicOwner = "globalThis.";
    private final EnumMap<Helper, String> helpers = new EnumMap<>(Helper.class);

    JsxParser(EcmaParser parser, JsxPragmas pragmas) {
        p = parser;
        in = p.in;
        this.pragmas = pragmas;
    }

    boolean automaticUsed() { return !helpers.isEmpty(); }

    void prelude(MappedWriter out, int prefix) {
        if (!pragmas.automatic()) {
            if (classicScopes.stream().noneMatch(scope -> scope.resolve("globalThis") != null)) return;
            if (prefix > 0) out.synthetic("\n");
            String name = p.names.allocate("__jsxRuntime");
            if (p.scope.resolve("globalThis") == null) {
                out.synthetic("const " + name + " = globalThis;\n");
            } else if (p.scope.resolve("global") == null) {
                out.synthetic("const " + name + " = global;\n");
            } else {
                out.synthetic("const " + name + " = { __nekoJsxFactory, __nekoJsxFragment };\n");
            }
            classicOwner = name + ".";
            return;
        }
        if (helpers.isEmpty()) return;
        var imports = new StringJoiner(", ");
        for (Helper helper : helpers.keySet()) {
            String name = p.names.allocate(helper.name());
            helpers.put(helper, name);
            if (helper != Helper.orderedElement) {
                imports.add(helper.name().equals(name) ? name : helper.name() + " as " + name);
            }
        }
        if (prefix > 0) out.synthetic("\n");
        out.synthetic("import { " + imports + " } from " + quote(pragmas.runtime()) + ";\n");
        if (helpers.containsKey(Helper.orderedElement)) {
            out.synthetic("function " + helpers.get(Helper.orderedElement)
                    + "(factory, type, before, key, after) { return factory(type, {...before, ...after}, key); }\n");
        }
    }

    private JsCode helper(Helper helper, int at) {
        helpers.put(helper, "");
        return out -> out.anchored(helpers.get(helper), at);
    }

    void element() {
        int at = in.start();
        in.reset(at);
        JsCode node = parseElement();
        // Replacing '<' removes a token boundary in expressions like return<label/>.
        if (at > 0 && EcmaScanner.wordPart(in.text.codePointBefore(at))) p.tree.insert(at, " ");
        p.tree.replace(at, in.pos(), node);
    }

    private JsCode parseElement() {
        p.enter();
        try {
            int at = in.pos();
            if (pragmas.automatic()) p.moduleAt(at);
            consume('<');
            boolean fragment = current() == '>';
            String tag = fragment ? "" : name(true);
            boolean intrinsic = !fragment && (tag.contains(":") || tag.contains("-")
                    || !tag.contains(".") && !tag.equals("this") && tag.charAt(0) >= 'a' && tag.charAt(0) <= 'z');
            List<TypeRef> typeArguments = p.typed && current() == '<' ? p.types.arguments() : List.of();
            List<Attribute> attrs = new ArrayList<>(3);
            Set<String> seen = new HashSet<>();
            in.skipTrivia();
            while (current() != '>' && current() != '/') {
                int key = in.pos();
                if (current() == '{') {
                    Item spread = braces(true, true);
                    attrs.add(new Attribute(key, null, spread));
                } else {
                    String name = name(false);
                    if (!seen.add(name)) throw in.source.error(key, "Duplicate JSX attribute '" + name + "'");
                    in.skipTrivia();
                    Item value;
                    if (current() == '=') {
                        consume('=');
                        in.skipTrivia();
                        value = attributeValue();
                    } else value = new Item(key, new Text("true", key), new Scalar(key, true), false);
                    attrs.add(new Attribute(key, name, value));
                }
                in.skipTrivia();
            }
            boolean selfClosing = current() == '/';
            if (selfClosing) consume('/');
            consume('>');
            List<Item> children = selfClosing ? List.of() : children(at, tag);
            if (p.checks != null && !fragment) {
                var entries = new ArrayList<Property>();
                for (var attr : attrs) {
                    if (intrinsic || !"key".equals(attr.name)) entries.add(new Property(attr.name, attr.item.value));
                }
                if (!children.isEmpty()) {
                    var first = children.getFirst();
                    Value body = children.stream().anyMatch(Item::spread) ? new Unknown(first.at)
                            : children.size() == 1 ? first.value
                            : new Elements(first.at, children.stream().map(Item::value).toList());
                    entries.add(new Property("children", body));
                }
                var props = new Fields(at, entries);
                if (intrinsic) {
                    if (pragmas.automatic() || pragmas.factory() == null) {
                        p.checks.intrinsic(pragmas.runtime(), p.options.modules(), tag, props);
                    }
                } else p.checks.component(p.scope, tag, typeArguments, props);
            }
            JsCode type = fragment ? null : intrinsic ? new Text(quote(tag), at) : component(tag, at);
            return pragmas.automatic() ? automatic(at, type, attrs, children) : classic(at, type, attrs, children);
        } finally { p.leave(); }
    }

    private JsCode component(String tag, int at) {
        Scope scope = p.scope;
        int dot = tag.indexOf('.');
        String base = dot < 0 ? tag : tag.substring(0, dot);
        p.names.reserve(base);
        Reference ref = new Reference(at + 1, scope, base);
        if (p.typed) p.declarations.reference(ref);
        String suffix = tag.substring(base.length());
        JsCode original = out -> out.anchored(scope.qualifiedName(base, at) + suffix, at);
        if (p.typed && dot >= 0 && tag.indexOf('.', dot + 1) < 0) {
            return p.declarations.access(ref, suffix.substring(1), true, original);
        }
        return original;
    }

    private Item attributeValue() {
        int at = in.pos();
        char c = current();
        if (c == '{') return braces(true, false);
        if (c == '<') return new Item(at, parseElement(), new Unknown(at), false);
        if (c != '"' && c != '\'') throw in.source.error(at, "Expected a quoted value, expression or element");
        int end = in.text.indexOf(c, at + 1);
        if (end < 0) throw in.source.error(at, "Unterminated JSX attribute");
        String value = decode(in.text.substring(at + 1, end));
        in.reset(end + 1);
        return new Item(at, new Text(quote(value), at), new Scalar(at, value), false);
    }

    private Item braces(boolean attribute, boolean mustSpread) {
        int at = in.pos();
        consume('{');
        boolean spread = in.eat("...");
        if (attribute && spread != mustSpread) throw in.error("Expected a JSX spread attribute or a named value");
        if (in.is("}")) {
            if (attribute || spread) throw in.error("Expected a JSX expression");
            in.take();
            return null;
        }
        int mark = p.tree.mark();
        int start = in.pos();
        Value fact = spread && attribute ? p.expr.assignment() : p.expr.expression();
        int end = in.require("}").start();
        var body = p.tree.region(mark, start, end);
        JsCode code = out -> {
            if (spread) out.anchored("...", at);
            boolean wrap = !attribute || !spread;
            if (wrap) out.anchored("(", at);
            body.print(out);
            if (wrap) out.anchored(")", end);
        };
        return new Item(at, code, fact, spread);
    }

    private List<Item> children(int open, String tag) {
        var items = new ArrayList<Item>(2);
        while (!in.text.startsWith("</", in.pos())) {
            int at = in.pos();
            if (at == in.text.length()) throw in.source.error(open, "Unclosed JSX element, expected '</" + tag + ">'");
            if (current() == '{') {
                Item child = braces(false, false);
                if (child != null) items.add(child);
            } else if (current() == '<') items.add(new Item(at, parseElement(), new Unknown(at), false));
            else {
                int end = at;
                while (end < in.text.length() && in.ch(end) != '<' && in.ch(end) != '{') {
                    if (in.ch(end) == '>' || in.ch(end) == '}') throw in.source.error(end,
                            "Unexpected '" + in.ch(end) + "' in JSX text. Escape it as an entity or expression");
                    end++;
                }
                String value = normalize(in.text.substring(at, end));
                if (!value.isEmpty()) items.add(new Item(at, new Text(quote(value), at), new Scalar(at, value), false));
                in.reset(end);
            }
        }
        int close = in.pos();
        in.reset(close + 2);
        String closing = current() == '>' ? "" : name(true);
        if (!closing.equals(tag)) {
            var pos = in.source.at(open);
            throw in.source.error(close, "Mismatched JSX closing tag, expected '</" + tag
                    + ">' for element opened at " + (pos.line() + 1) + ":" + (pos.column() + 1));
        }
        in.skipTrivia();
        consume('>');
        return List.copyOf(items);
    }

    private JsCode classic(int at, JsCode type, List<Attribute> attrs, List<Item> children) {
        List<JsCode> args = new ArrayList<>(children.size() + 2);
        if (type == null && pragmas.fragment() != null) type = component(pragmas.fragment(), at);
        if (type != null) {
            args.add(type);
            args.add(props(at, attrs, List.of(), false));
        }
        for (var child : children) args.add(child.code);
        if (type != null && pragmas.factory() != null) {
            return new Call(component(pragmas.factory(), at), args, at);
        }
        classicScopes.add(p.scope);
        String factory = type == null ? "__nekoJsxFragment" : "__nekoJsxFactory";
        return new Call(out -> out.anchored(classicOwner + factory, at), args, at);
    }

    private JsCode automatic(int at, JsCode type, List<Attribute> attrs, List<Item> children) {
        boolean many = children.size() > 1 || !children.isEmpty() && children.getFirst().spread;
        JsCode factory = helper(many ? Helper.jsxs : Helper.jsx, at);
        if (type == null) type = helper(Helper.Fragment, at);
        for (int i = 0; i < attrs.size(); i++) {
            Attribute attr = attrs.get(i);
            if (!"key".equals(attr.name)) continue;
            var left = attrs.subList(0, i);
            var right = attrs.subList(i + 1, attrs.size());
            if ((!right.isEmpty() || !children.isEmpty()) && !(attr.item.code instanceof Text)) {
                // Snapshot each spread in its own object literal. No user expression moves into a
                // callback, so await, yield, super and arguments retain their enclosing function.
                return new Call(helper(Helper.orderedElement, at), List.of(factory, type,
                        props(at, left, List.of(), false), attr.item.code, props(at, right, children, many)), at);
            }
            var rest = new ArrayList<>(left);
            rest.addAll(right);
            return new Call(factory, List.of(type, props(at, rest, children, many), attr.item.code), at);
        }
        return new Call(factory, List.of(type, props(at, attrs, children, many)), at);
    }

    private JsCode props(int at, List<Attribute> attrs, List<Item> children, boolean many) {
        if (attrs.isEmpty() && children.isEmpty()) return new Text("null", at);
        var fields = new ArrayList<JsCode>(attrs.size() + 1);
        for (var attr : attrs) {
            if (attr.name == null) fields.add(attr.item.code);
            else fields.add(out -> {
                String key = attr.name.equals("__proto__") ? "['__proto__']"
                        : attr.name.contains("-") || attr.name.contains(":") ? quote(attr.name) : attr.name;
                out.anchored(key + ": ", attr.at);
                attr.item.code.print(out);
            });
        }
        if (!children.isEmpty()) fields.add(out -> {
            int first = children.getFirst().at;
            out.anchored(many ? "children: [" : "children: ", first);
            for (int i = 0; i < children.size(); i++) {
                if (i != 0) out.anchored(", ", first);
                children.get(i).code.print(out);
            }
            if (many) out.anchored("]", first);
        });
        return out -> {
            out.anchored("{", at);
            separated(fields, out, at);
            out.anchored("}", at);
        };
    }

    private char current() { return in.ch(in.pos()); }

    private void consume(char c) {
        if (current() != c) throw in.source.error(in.pos(), "Expected '" + c + "' in JSX");
        in.reset(in.pos() + 1);
    }

    private String name(boolean tag) {
        StringBuilder result = new StringBuilder();
        while (true) {
            in.skipTrivia();
            int start = in.pos();
            if (start == in.text.length() || !EcmaScanner.wordStart(in.text.codePointAt(start))) {
                throw in.source.error(start, "Expected a JSX name");
            }
            int end = start;
            while (end < in.text.length()) {
                int cp = in.text.codePointAt(end);
                if (cp != '-' && !EcmaScanner.wordPart(cp)) break;
                end += Character.charCount(cp);
            }
            result.append(in.text, start, end);
            in.reset(end);
            in.skipTrivia();
            if (current() != ':' && !(tag && current() == '.')) return result.toString();
            result.append(current());
            in.reset(in.pos() + 1);
        }
    }

    private static String normalize(String raw) {
        if (raw.indexOf('\n') < 0 && raw.indexOf('\r') < 0) return decode(raw);
        if (raw.isBlank()) return "";
        String[] lines = LINE_BREAK.split(raw, -1);
        int last = lines.length - 1;
        StringJoiner words = new StringJoiner(" ");
        for (int i = 0; i <= last; i++) {
            String line = lines[i];
            if (i != 0) line = line.stripLeading();
            if (i != last) line = line.stripTrailing();
            if (!line.isEmpty()) words.add(line);
        }
        return decode(words.toString());
    }

    private static String decode(String raw) {
        if (!raw.contains("&")) return raw;
        var matcher = ENTITY.matcher(raw);
        StringBuilder out = new StringBuilder();
        int previous = 0;
        while (matcher.find()) {
            out.append(raw, previous, matcher.start());
            String entity = matcher.group(1);
            int value = entity.charAt(0) != '#' ? JsxEntities.codePoint(entity) : numericEntity(entity);
            if (Character.isValidCodePoint(value) && (value < 0xd800 || value > 0xdfff)) out.appendCodePoint(value);
            else out.append(matcher.group());
            previous = matcher.end();
        }
        return out.append(raw, previous, raw.length()).toString();
    }

    private static int numericEntity(String entity) {
        int radix = entity.charAt(1) == 'x' || entity.charAt(1) == 'X' ? 16 : 10;
        int value = 0;
        for (int i = radix == 16 ? 2 : 1; i < entity.length(); i++) {
            value = value * radix + Character.digit(entity.charAt(i), radix);
            if (value > Character.MAX_CODE_POINT) return -1;
        }
        return value;
    }
}
