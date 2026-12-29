package com.tkisor.nekojs.core.compiler.ecma;

import com.tkisor.nekojs.core.compiler.ecma.EcmaScanner.Token;
import com.tkisor.nekojs.core.compiler.js.JsCode;
import com.tkisor.nekojs.core.types.TypeRef;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import static com.tkisor.nekojs.core.compiler.ecma.Syntax.*;

/// Parses declarations in their original scope. A value-producing declaration is lowered only
/// after its body has been parsed, so nested scopes keep their own imports, names and origins.
final class Declarations {
    private final EcmaParser p;
    private final EcmaScanner in;
    private final Syntax tree;
    private final List<Reference> exports = new ArrayList<>();
    private final List<Reference> references = new ArrayList<>();
    private final Map<Scope.TypeBinding, EnumConstants> ambientEnums = new IdentityHashMap<>();
    private final Map<Reference, ConstantRead> reads = new IdentityHashMap<>();
    private int qualifiedDepth;
    private boolean moduleDeclaration;
    private boolean requireAlias;
    private int exportAssignment = -1;

    Declarations(EcmaParser parser) {
        p = parser;
        in = p.in;
        tree = p.tree;
    }

    boolean hasModuleDeclaration() { return moduleDeclaration && !requireAlias; }

    boolean hasQualifiedBindings() { return qualifiedDepth != 0; }

    void reference(Reference ref) { references.add(ref); }

    /// Resolve only after binding. A declaration may follow its use and a later local
    /// declaration may shadow the enum for the entire enclosing scope.
    private static final class ConstantRead {
        final String key;
        final boolean tag;
        String replacement;

        ConstantRead(String key, boolean tag) {
            this.key = key;
            this.tag = tag;
        }
    }

    JsCode access(Reference ref, String key, boolean tag, JsCode original) {
        var read = new ConstantRead(key, tag);
        reads.put(ref, read);
        return out -> {
            if (read.replacement == null) original.print(out);
            else out.anchored(read.replacement, ref.at());
        };
    }

    void access(Reference ref, String key, int mark, int start) {
        if (!p.typed || key.equals("of") && in.is("<")) return;
        switch (in.peek().text()) {
            case "=", "++", "--", "+=", "-=", "*=", "/=", "%=", "**=", "|=", "&=", "^=", "&&=", "||=",
                    "??=", "<<=", ">>=", ">>>=" -> { return; }
        }
        var original = tree.region(mark, start, in.pos());
        tree.replace(start, in.pos(), access(ref, key, false, original));
    }

    /// A later value declaration can merge with an earlier type declaration.
    /// Never infer an export's runtime availability from another file.
    void validateBindings() {
        if (exportAssignment >= 0 && p.scope.resolve("module") != null) {
            throw in.source.error(exportAssignment, "An export assignment requires the CommonJS module binding");
        }
        for (var ref : exports) {
            Scope scope = ref.scope();
            String name = ref.name();
            if (scope.resolve(name) == null && (scope.type(name) != null || scope.namespaces.containsKey(name))) {
                throw in.source.error(ref.at(), "'" + name + "' has no runtime value. Use export type { " + name + " }");
            }
        }
        if (ambientEnums.isEmpty()) return;
        int budget = 4 << 20;
        for (var ref : references) {
            var constants = ambientEnums.get(ref.scope().type(ref.name()));
            if (constants == null || ref.scope().resolve(ref.name()) != null) continue;
            var read = reads.get(ref);
            Object value = read == null ? null : constants.values.get(read.key);
            if (value == null || read.tag && !(value instanceof String)) {
                throw in.source.error(ref.at(), "Declared const enum '" + ref.name()
                        + "' has no runtime value. Select a statically known member or import a value");
            }
            read.replacement = value instanceof String s ? JsCode.quote(s) : "(" + Literals.numericText((double) value) + ")";
            if ((budget -= read.replacement.length()) < 0) {
                throw in.source.error(ref.at(), "Constant enum output limit exceeded");
            }
        }
    }

    boolean statement() {
        int start = in.start();
        int mark = tree.mark();
        var annotations = p.decorators.read();
        boolean exported = in.eat("export");
        boolean nested = exported && p.scope.container != null;
        if (exported && !nested && !p.moduleScope()) {
            throw in.source.error(start, "An export declaration requires module or namespace scope");
        }
        boolean defaultExport = exported && in.eat("default");
        if (exported && annotations == null) annotations = p.decorators.read();
        if (annotations != null && !in.is("class") && !(in.is("abstract") && in.next().is("class"))) {
            throw p.decorators.unsupported(annotations);
        }
        boolean publish = exported && !nested;
        if (publish && p.typed && !defaultExport && in.eat("=")) {
            if (exportAssignment >= 0) throw in.source.error(start, "Duplicate export assignment");
            exportAssignment = start;
            var module = new Reference(start, p.scope, "module");
            p.commonJs.add(module);
            tree.replace(start, in.pos(), new JsCode.Text("module.exports =", start));
            var value = p.expr.assignment();
            if (p.api != null) p.api.assignment(p.scope, new Member(start, module, "exports", start, -1), value);
            p.endStatement();
            p.scope.runtime = true;
            return true;
        }
        if (publish) moduleDeclaration = true;
        if (nested) tree.erase(start, in.pos());
        boolean afterUsing = p.scope.parent == null && p.scope.resources != null;
        if (afterUsing && publish) {
            if (defaultExport && !in.is("class") && !in.is("function") && !in.is("async")) {
                tree.replace(start, in.pos(), p.scope.resources.defaultAssignment(start));
            } else if (!in.is("let") && !in.is("const") && !in.is("var") && !in.is("type") && !in.is("interface")) {
                throw in.source.error(start, "Move this export before the first top-level using declaration");
            }
        }
        if (!defaultExport && in.is("import") && !in.next().is("(") && !in.next().is(".")) {
            if (!p.moduleScope() && p.scope.container == null) throw in.error("A static import requires module scope");
            int importStart = in.take().start();
            if (p.typed && aliasImport(importStart, exported, nested)) return true;
            if (afterUsing) throw in.source.error(start, "Move static imports before the first top-level using declaration");
            if (exported || !p.moduleScope()) throw in.source.error(start, "Expected an import alias");
            moduleDeclaration = true;
            moduleItems(start, mark, true);
            return true;
        }
        if (exported && !defaultExport && (in.is("{") || in.is("*")
                || p.typed && in.is("type") && (in.next().is("{") || in.next().is("*")))) {
            moduleItems(start, mark, false);
            return true;
        }
        if (p.typed) {
            if (in.is("declare") && !in.next().newline() && switch (in.next().text()) {
                case "const", "let", "var", "function", "class", "abstract", "type", "interface",
                        "namespace", "module", "enum", "global" -> true;
                default -> false;
            }) {
                in.take();
                boolean global = in.is("global") && p.moduleScope();
                int body = in.start();
                Token declaredType = switch (in.peek().text()) {
                    case "class", "namespace", "interface", "type", "enum", "module" -> in.next();
                    default -> null;
                };
                ambient(p.api != null && (global || publish) ? p.api.ambientReferences : null);
                if (p.api != null && global) p.api.augmentation(body, in.pos());
                if (p.api != null && publish && declaredType != null && declaredType.name()) {
                    if (p.scope.type(declaredType.text()) == null) opaqueType(declaredType);
                    p.api.type(p.scope, declaredType, start, in.pos(), true);
                }
                erase(mark, start);
                return true;
            }
            if ((in.is("type") || in.is("interface")) && declarationNameFollows()) {
                Token name = typeDeclaration();
                if (nested) p.scope.namespace.types.put(name.text(), p.scope.types.get(name.text()));
                if (p.api != null) p.api.type(p.scope, name, start, in.pos(), publish);
                erase(mark, start);
                return true;
            }
            if ((in.is("namespace") || in.is("module")) && declarationNameFollows()) {
                in.take();
                namespace(mark, start, exported);
                return true;
            }
            if (in.is("const") && in.next().is("enum")) in.take();
            if (in.eat("enum")) {
                enumeration(mark, start, exported, false);
                return true;
            }
            if (in.is("abstract") && in.next().is("class")) p.flag("abstract");
            if (in.is("using") && declarationNameFollows()) throw in.error("A using declaration cannot be exported");
        }

        Token name = null;
        boolean async = in.is("async") && !in.next().newline() && in.next().is("function") && in.eat("async");
        if (in.is("function")) {
            var function = p.function(true, async, defaultExport);
            name = function.name();
            if (p.api != null) p.api.value(p.scope, name, function.value(), start, function.overload(), publish, defaultExport);
            if (function.overload()) { erase(mark, start); return true; }
        } else if (in.is("class")) {
            var cls = p.classValue(true, publish, defaultExport, annotations, mark, start);
            name = cls.name();
            if (p.api != null) p.api.value(p.scope, name, cls.value(), start, false, publish, defaultExport);
        } else if (in.is("const") || in.is("let") || in.is("var")) {
            variables(nested, false, start, publish);
        } else if (defaultExport) {
            Value value = p.expr.assignment();
            if (p.typed && value instanceof Reference ref) exports.add(ref);
            if (p.api != null && publish) p.api.value(p.scope, null, value, start, false, true, true);
            p.endStatement();
        } else if (exported) throw in.error("Expected an exported declaration");
        else return false;

        p.scope.runtime = true;
        if (exported && !nested) p.moduleAt(start);
        if (name != null && exported && !defaultExport) {
            p.bind(name.text()).exported = true;
            if (nested) {
                expose(name);
                if (p.scope.types.containsKey(name.text())) {
                    p.scope.namespace.types.put(name.text(), p.scope.types.get(name.text()));
                }
            }
        }
        return true;
    }

    private boolean declarationNameFollows() {
        Token name = in.next();
        return name.name() && !name.newline() && !name.is("in") && !name.is("instanceof");
    }

    void validateModuleMode(boolean esm) {
        if (exportAssignment >= 0 && esm) throw in.source.error(exportAssignment,
                "An export assignment cannot be combined with runtime ESM syntax");
    }

    private boolean aliasImport(int start, boolean exported, boolean nested) {
        int mark = tree.mark();
        int cursor = in.pos();
        boolean typeOnly = in.is("type") && in.next().name() && in.eat("type");
        if (!in.peek().name() || !in.next().is("=")) {
            in.reset(cursor);
            return false;
        }
        Token id = in.take();
        in.take();
        int prefixEnd = in.pos();
        Token root = in.name();
        boolean external = root.is("require") && in.eat("(");
        String from = null;
        Value target;
        if (external) {
            if (!p.moduleScope()) throw in.source.error(start, "External import aliases require module scope");
            if (!in.peek().string()) throw in.error("Expected a module specifier");
            from = Literals.string(in.take());
            in.require(")");
            target = new Unknown(root.start());
        } else {
            target = typeOnly ? new Unknown(root.start()) : p.reference(root, false);
            while (in.eat(".")) {
                Token key = in.name();
                target = target instanceof Reference ref
                        ? new Member(root.start(), ref, key.text(), key.start(), key.end()) : new Unknown(root.start());
            }
        }
        p.endStatement();
        opaqueType(id);
        if (typeOnly) {
            if (external) moduleDeclaration = true;
            erase(mark, start);
            return true;
        }
        requireAlias |= external;
        var symbol = p.bind(id.text());
        if (symbol.declared) throw in.source.error(id.start(), "Duplicate import binding " + id.text());
        symbol.declared = true;
        p.scope.runtime = true;
        boolean publish = exported && !nested;
        if (publish) p.moduleAt(start);
        var rest = tree.region(mark, prefixEnd, in.pos());
        tree.replace(start, in.pos(), JsCode.compose(start, "const ", id.text(), " =", rest));
        if (nested) expose(id);
        if (p.api != null) {
            p.api.value(p.scope, id, target, start, false, publish, false);
            if (external) p.api.imported(symbol, from, "default");
        }
        return true;
    }

    private void erase(int mark, int start) {
        tree.discard(mark);
        if (p.scope.runtime && !in.done() && switch (in.peek().text()) {
            case "[", "(", "+", "-", "/", "/=", "`", "<" -> true;
            default -> false;
        }) tree.insert(start, ";");
        tree.erase(start, in.pos());
    }

    void variables(boolean nested, boolean loop, int start, boolean publish) {
        Token kind = in.take();
        var owner = kind.is("var") ? p.scope.varScope() : p.scope;
        if (nested) tree.erase(kind.start(), kind.end());
        boolean hoist = publish && p.scope.resources != null;
        if (hoist) tree.erase(start, kind.end());
        while (true) {
            int patternStart = in.start();
            int mark = tree.mark();
            boolean simple = in.peek().name();
            if (hoist && !simple) throw in.error("Use a named export after a top-level using declaration");
            if (nested && !simple) tree.insert(patternStart, kind.text() + " ");
            var names = p.binding(owner);
            if (hoist) p.scope.resources.export(names.getFirst().text());
            int patternEnd = in.pos();
            p.flag("!");
            TypeRef type = p.annotation();
            if (simple) owner.bind(names.getFirst().text()).annotate(p.scope, type);
            Value value = null;
            if (in.eat("=")) {
                value = p.expr.assignment(loop);
                if (p.checks != null && simple && kind.is("const")) {
                    var symbol = owner.bind(names.getFirst().text());
                    if (value instanceof FunctionValue function) symbol.signature = function.signature();
                    if (value instanceof Fields fields && type == null) symbol.members = fields;
                }
                p.expect(type, value);
            } else if (kind.is("const") && !loop) throw in.error("Expected a const initializer");
            if (p.api != null) {
                for (Token name : names) {
                    p.api.value(owner, name, simple ? value : null, start, false, publish, false);
                }
            }
            if (nested) {
                for (Token name : names) {
                    var symbol = owner.bind(name.text());
                    symbol.qualified = true;
                    owner.namespace.exports.add(name.text());
                    if (!simple) {
                        symbol.patternStart = patternStart;
                        symbol.patternEnd = patternEnd;
                        expose(name);
                    }
                }
                if (simple) {
                    Token name = names.getFirst();
                    var initializer = tree.region(mark, name.end(), in.pos());
                    if (value == null) tree.erase(name.start(), in.pos());
                    else tree.replace(name.start(), in.pos(), out -> {
                        out.anchored(owner.parameter + "." + name.text(), name.start());
                        initializer.print(out);
                        out.synthetic(";");
                    });
                }
            }
            if (!in.is(",")) break;
            Token comma = in.take();
            // Publish each declarator before evaluating the next initializer.
            if (nested) tree.erase(comma.start(), comma.end());
        }
        if (!loop) p.endStatement();
    }

    private void expose(Token name) {
        String key = name.text();
        Scope owner = p.scope;
        owner.namespace.exports.add(key);
        tree.replace(in.pos(), in.pos(), out ->
                out.anchored("; " + owner.parameter + "." + key + " = " + key + ";", name.start()));
    }

    private Token typeDeclaration() {
        boolean alias = in.take().is("type");
        Token name = in.name();
        var defaults = new java.util.LinkedHashMap<String, TypeRef>();
        var parameters = p.types.parameters(defaults);
        TypeRef type;
        if (alias) {
            in.require("=");
            type = p.types.type();
            p.endStatement();
        } else {
            var bases = new ArrayList<TypeRef>();
            if (in.eat("extends")) {
                do { bases.add(p.types.type()); } while (in.eat(","));
            }
            type = p.types.object();
            if (!bases.isEmpty()) {
                bases.add(type);
                type = new TypeRef.Intersection(name.start(), bases);
            }
            in.eat(";");
        }
        p.scope.bindType(name.text(), parameters, type, defaults, !alias);
        return name;
    }

    private void ambient(Set<String> references) {
        if (in.is("type") || in.is("interface")) { typeDeclaration(); return; }
        if (in.is("const") && in.next().is("enum")) {
            int start = in.take().start();
            in.take();
            enumeration(tree.mark(), start, false, true);
            in.eat(";");
            return;
        }
        if (in.is("abstract") && in.next().is("class")) in.take();
        if (in.is("const") || in.is("let") || in.is("var")) {
            in.take();
            do {
                in.name();
                if (in.eat(":")) p.types.type();
                if (in.eat("=")) p.expr.assignment();
            } while (in.eat(","));
            p.endStatement();
        } else if (in.eat("function")) {
            in.name();
            p.types.parameters();
            p.types.balanced("(", ")");
            if (in.eat(":")) p.types.type();
            p.endStatement();
        } else {
            while (!in.is("{") && !in.is(";")) in.take();
            if (in.is("{")) p.types.balanced("{", "}", references);
            in.eat(";");
        }
    }

    private record ImportName(String exported, Token local) {}
    private record ExportName(Token local, String name, boolean typeOnly) {}

    private void opaqueType(Token name) {
        p.scope.bindType(name.text(), List.of(), new TypeRef.Opaque(name.start()));
    }

    private boolean typeOnlyItem() {
        if (!in.is("type") || !in.next().name() && !in.next().string()) return false;
        if (!in.next().is("as")) return true;
        int mark = in.pos();
        in.take();
        in.take();
        // "type as" names a type called as. "type as T" aliases the value type.
        boolean typeOnly = in.is(",") || in.is("}") || in.is("as") && (in.next().name() || in.next().string());
        in.reset(mark);
        return typeOnly;
    }

    private void moduleItems(int start, int mark, boolean importing) {
        boolean typesOnly = p.typed && in.is("type") && !in.next().is("from")
                && !in.next().is(",") && in.eat("type");
        if (importing && !typesOnly && in.is("defer") && in.next().is("*")) in.take();
        List<ImportName> bindings = new ArrayList<>();
        List<ImportName> erasedBindings = p.api != null && importing ? new ArrayList<>() : null;
        List<ExportName> exported = p.api != null && !importing ? new ArrayList<>() : null;
        boolean sideEffect = importing && in.peek().string();
        String wildcard = null;
        if (!sideEffect) {
            boolean list = true;
            if (importing && in.peek().name()) {
                bindings.add(new ImportName("default", in.name()));
                list = in.eat(",");
            }
            if (list && in.eat("*")) {
                if (in.eat("as")) {
                    Token name = in.name();
                    bindings.add(new ImportName("*", name));
                    if (exported != null) wildcard = name.text();
                } else if (importing) throw in.error("Expected a namespace import alias");
                else wildcard = "*";
            } else if (list) {
                in.require("{");
                while (!in.eat("}")) {
                    int item = in.start();
                    boolean erased = p.typed && typeOnlyItem() && in.eat("type");
                    Token first = in.peek().string() ? in.take() : in.name();
                    Token alias = in.eat("as") ? (in.peek().string() ? in.take() : in.name()) : first;
                    if (exported != null) exported.add(new ExportName(first, Literals.string(alias), typesOnly || erased));
                    boolean comma = in.eat(",");
                    if (erased) {
                        if (importing) opaqueType(alias);
                        if (erasedBindings != null) erasedBindings.add(new ImportName(Literals.string(first), alias));
                        tree.erase(item, in.pos());
                    } else bindings.add(new ImportName(Literals.string(first), importing ? alias : first));
                    if (!comma) { in.require("}"); break; }
                }
            }
        }
        String from = null;
        if (sideEffect || in.eat("from")) {
            if (!in.peek().string()) throw in.error("Expected a module specifier");
            from = Literals.string(in.take());
            if (in.eat("with") || in.eat("assert")) p.types.balanced("{", "}");
        } else if (importing) throw in.error("Expected 'from' and a module specifier");
        p.endStatement();
        if (erasedBindings != null) {
            for (var item : erasedBindings) p.api.typeImport(from, item.exported(), item.local().text());
            for (var item : bindings) p.api.typeImport(from, item.exported(), item.local().text());
        }
        if (exported != null) {
            if (wildcard != null && from != null) p.api.reexport(from, "*", wildcard, typesOnly);
            for (var item : exported) {
                if (from == null) p.api.alias(p.scope, item.local(), item.name(), item.typeOnly());
                else p.api.reexport(from, Literals.string(item.local()), item.name(), item.typeOnly());
            }
        }
        if (typesOnly) {
            if (importing) for (ImportName item : bindings) opaqueType(item.local);
            erase(mark, start);
            return;
        }
        p.moduleAt(start);
        if (importing) {
            for (ImportName item : bindings) {
                var symbol = p.bind(item.local.text());
                if (symbol.declared) throw in.source.error(item.local.start(), "Duplicate import binding " + item.local.text());
                symbol.declared = true;
                opaqueType(item.local);
                symbol.schema = "nekojs:types".equals(from) && "Schema".equals(item.exported);
                if (p.api != null) p.api.imported(symbol, from, item.exported());
            }
        } else if (p.typed && from == null) {
            for (ImportName item : bindings) {
                exports.add(new Reference(item.local.start(), p.scope, item.exported));
            }
        }
    }

    private Supplier<String> introduction(Scope parent, String name, boolean exported) {
        var symbol = parent.bind(name);
        boolean topExport = exported && parent.container == null && !symbol.exported;
        if (topExport) p.moduleAt(in.pos());
        symbol.exported |= exported;
        if (symbol.declared) return () -> topExport ? "export { " + name + " }; " : "";
        symbol.declared = true;
        return () -> {
            String init = exported && parent.container != null ? " = " + parent.parameter + "." + name : "";
            return (topExport ? "export " : "") + "var " + name + init + "; ";
        };
    }

    private void namespace(int mark, int start, boolean exported) {
        p.enter();
        Token key = in.name();
        String name = key.text();
        p.names.reserve(name);
        Scope parent = p.scope;
        boolean attached = parent.container != null && exported;
        var spaces = attached ? parent.namespace.nested : parent.namespaces;
        p.scope = new Scope(parent, true);
        p.scope.container = name;
        p.scope.namespace = spaces.computeIfAbsent(name, ignored -> new Scope.Namespace());
        qualifiedDepth++;
        tree.discard(mark);
        int bodyStart;
        int bodyEnd;
        if (in.eat(".")) {
            bodyStart = in.start();
            namespace(mark, bodyStart, true);
            bodyEnd = in.pos();
        } else {
            bodyStart = in.require("{").end();
            p.beginStatements();
            while (!in.is("}")) p.statement();
            p.resources.finish(in.start());
            bodyEnd = in.take().start();
        }
        qualifiedDepth--;
        Scope inner = p.scope;
        p.scope = parent;
        p.leave();
        if (!inner.runtime) { erase(mark, start); return; }
        parent.runtime = true;
        if (attached) parent.namespace.exports.add(name);
        var introduction = introduction(parent, name, exported);
        var body = tree.region(mark, bodyStart, bodyEnd);
        tree.replace(start, in.pos(), out -> {
            inner.parameter = inner.shadowed ? p.names.allocate(name) : name;
            String property = attached ? parent.parameter + "." + name + " = " : "";
            out.anchored(introduction.get() + "(function (" + inner.parameter + ") {", start);
            body.print(out);
            out.anchored("})(" + property + name + " || (" + name + " = {}));", bodyEnd);
        });
    }

    private record EnumMember(int at, String key, JsCode value, boolean string) {}

    private void enumeration(int mark, int start, boolean exported, boolean ambient) {
        Token id = in.name();
        String name = id.text();
        p.names.reserve(name);
        Scope parent = p.scope;
        if (!ambient) parent.runtime = true;
        var introduction = ambient ? null : introduction(parent, name, exported);
        p.scope = new Scope(parent, true);
        Scope inner = p.scope;
        inner.container = name;
        qualifiedDepth++;
        tree.discard(mark);
        in.require("{");
        var members = new ArrayList<EnumMember>();
        boolean attached = exported && parent.container != null;
        var symbol = ambient ? new Scope.Symbol() : parent.bind(name);
        if (attached) symbol.enumeration = parent.namespace.enums.computeIfAbsent(name, EnumConstants::new);
        if (symbol.enumeration == null) symbol.enumeration = new EnumConstants(name);
        inner.enumConstants = symbol.enumeration;
        var constants = inner.enumConstants.values;
        for (String label : constants.keySet()) p.bind(label).qualified = true;
        Object previous = -1.0;
        String priorKey = null;
        while (!in.eat("}")) {
            boolean computed = in.eat("[");
            Token key = in.peek();
            String label;
            if (computed && in.eat("`")) {
                if (in.templateSegment()) throw in.source.error(key.start(), "Expected a static string literal enum key");
                label = Literals.templatePart(in.text.substring(key.end(), in.pos() - 1));
            } else {
                if (computed && !key.string()) throw in.error("Expected a string literal enum key");
                label = Literals.string(key.string() ? in.take() : in.name());
            }
            if (computed) in.require("]");
            if (label == null) throw in.source.error(key.start(), "Invalid enum member name");
            String quoted = new com.google.gson.JsonPrimitive(label).toString();
            Object constant = null;
            JsCode value;
            if (in.eat("=")) {
                int at = in.start();
                Value expr = p.expr.assignment();
                value = tree.region(mark, at, in.pos());
                constant = inner.enumConstants.value(expr);
                if (constant instanceof Double n && Double.isFinite(n)) {
                    value = new JsCode.Text(Literals.numericText(n == 0 ? 0 : n), at);
                } else if (constant instanceof String text) {
                    value = new JsCode.Text(new com.google.gson.JsonPrimitive(text).toString(), at);
                }
            } else if (previous instanceof Double d) {
                constant = d + 1;
                value = new JsCode.Text(Literals.numericText(d + 1), key.start());
            } else if (previous instanceof String) throw in.source.error(key.start(), "An enum member after a string needs an initializer");
            else {
                String last = priorKey;
                value = out -> out.anchored(inner.parameter + "[" + last + "] + 1", key.start());
            }
            previous = constant;
            priorKey = quoted;
            if (constant instanceof String || constant instanceof Double d && Double.isFinite(d)) constants.put(label, constant);
            else inner.enumConstants.complete = false;
            members.add(new EnumMember(key.start(), quoted, value, constant instanceof String));
            Scope.Symbol member = p.bind(label);
            member.qualified = true;
            member.availableFrom = in.pos();
            if (!in.eat(",")) { in.require("}"); break; }
        }
        qualifiedDepth--;
        p.scope = parent;
        if (attached) parent.namespace.exports.add(name);
        TypeRef type = inner.enumConstants.complete && !constants.isEmpty()
                ? new TypeRef.Enumeration(start, name, List.copyOf(constants.values()))
                : new TypeRef.Opaque(start);
        var binding = new Scope.TypeBinding(parent, List.of(), type);
        parent.types.put(name, binding);
        if (attached) parent.namespace.types.put(name, binding);
        constants.forEach((label, literal) -> {
            var member = new Scope.TypeBinding(parent, List.of(), new TypeRef.Literal(start, literal));
            parent.types.put(name + "." + label, member);
            if (attached) parent.namespace.types.put(name + "." + label, member);
        });
        if (ambient) {
            ambientEnums.put(binding, inner.enumConstants);
            return;
        }
        if (p.api != null) p.api.enumeration(parent, id, constants, start, exported && !attached);
        tree.replace(start, in.pos(), out -> {
            inner.parameter = inner.shadowed ? p.names.allocate(name) : name;
            String property = attached ? parent.parameter + "." + name + " = " : "";
            out.anchored(introduction.get() + "(function (" + inner.parameter + ") { ", start);
            for (EnumMember member : members) {
                String target = inner.parameter + "[" + member.key + "]";
                out.anchored((member.string ? "" : inner.parameter + "[") + target + " = ", member.at);
                member.value.print(out);
                out.anchored((member.string ? "" : "] = " + member.key) + "; ", member.at);
            }
            out.anchored("})(" + property + name + " || (" + name + " = {}));", id.start());
        });
    }
}
