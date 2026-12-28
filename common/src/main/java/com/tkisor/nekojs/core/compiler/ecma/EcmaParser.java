package com.tkisor.nekojs.core.compiler.ecma;

import com.tkisor.nekojs.core.compiler.MappedWriter;
import com.tkisor.nekojs.core.compiler.ecma.EcmaScanner.Token;
import com.tkisor.nekojs.core.compiler.frontend.Compilation;
import com.tkisor.nekojs.core.compiler.frontend.CompileOptions;
import com.tkisor.nekojs.core.compiler.js.NameAllocator;
import com.tkisor.nekojs.core.compiler.source.SourceText;
import com.tkisor.nekojs.core.types.TypeRef;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.tkisor.nekojs.core.compiler.ecma.Syntax.*;

/// A file-local parser, binder and lowering session. Imports are recorded, never resolved here.
final class EcmaParser {
    private static final Set<String> MODIFIERS = Set.of("public", "private", "protected", "readonly", "override");
    final EcmaScanner in;
    final boolean typed;
    final boolean tags;
    final CompileOptions options;
    final Syntax tree = new Syntax();
    final NameAllocator names = new NameAllocator();
    final TypeParser types;
    final ExpressionParser expr;
    final JsxParser jsx;
    final Declarations declarations;
    final LocalChecks checks;
    final List<Reference> commonJs = new ArrayList<>();
    final List<Member> invalidSchemaCalls = new ArrayList<>();
    Scope scope = new Scope(null, true);
    private final EcmaDialect dialect;
    private final Map<Integer, Boolean> arrowParameters;
    private int depth;
    private int module = -1;
    private int schemaCharacters = 4 << 20;

    EcmaParser(SourceText source, EcmaDialect dialect, CompileOptions options) {
        this(new EcmaScanner(source), dialect, options, null);
    }

    private EcmaParser(EcmaScanner scanner, EcmaDialect dialect, CompileOptions options, EcmaParser probeFrom) {
        this.dialect = dialect;
        in = scanner;
        depth = probeFrom == null ? 0 : probeFrom.depth;
        arrowParameters = probeFrom == null ? new HashMap<>() : probeFrom.arrowParameters;
        this.options = options;
        typed = dialect.typed;
        tags = dialect.tags;
        types = new TypeParser(in);
        expr = new ExpressionParser(this);
        jsx = new JsxParser(this);
        declarations = new Declarations(this);
        checks = probeFrom == null && typed && options.checkTypes()
                ? new LocalChecks(scanner.source) : null;
    }

    Compilation compile() {
        int prefix = in.text.startsWith("\uFEFF") ? 1 : 0;
        if (in.text.startsWith("#!")) prefix = in.start();
        boolean directives = true;
        while (!in.done()) {
            int end = directives ? directiveEnd() : -1;
            statement();
            if (in.pos() == end) prefix = end;
            else directives = false;
        }
        if (typed) declarations.validateBindings();
        if (jsx.automaticUsed()) {
            for (Reference ref : commonJs) {
                if (ref.scope().resolve(ref.name()) == null) {
                    throw in.source.error(ref.at(), "Automatic JSX imports cannot be combined with "
                            + (ref.name().equals("module") ? "module.exports" : "exports")
                            + ". Use ESM exports or classic JSX.");
                }
            }
        }
        if (module >= 0 && !options.modulesAllowed()) {
            throw in.source.error(module, "This script requires ES modules. Enable ESM authoring or remove the module dependency.");
        }
        for (Member call : invalidSchemaCalls) {
            var receiver = call.receiver();
            var symbol = receiver.scope().resolve(receiver.name());
            if (symbol != null && symbol.schema) {
                throw in.source.error(call.property(), "NEKO-1035", "Expected a direct Schema.of<T>() call with no value arguments");
            }
        }
        var body = tree.region(0, prefix, in.text.length());
        var findings = checks == null ? List.<Compilation.Finding>of() : checks.finish();
        MappedWriter out = new MappedWriter(in.source);
        out.copy(0, prefix);
        jsx.prelude(out, prefix);
        body.print(out);
        return new Compilation(out.finish(), findings);
    }

    /// A string literal can also be the first operand of a larger expression.
    private int directiveEnd() {
        if (!in.peek().string()) return -1;
        var next = in.next();
        return next.is(";") ? next.end() : in.peek().end();
    }

    void moduleAt(int at) { if (module < 0) module = at; }
    boolean moduleScope() { return scope.parent == null && depth == 1; }

    void enter() {
        if (depth >= 160) throw in.error("Syntax nesting limit exceeded");
        depth++;
    }
    void leave() { depth--; }

    void expect(TypeRef type, Value value) {
        if (checks != null && type != null) checks.expect(scope, type, value);
    }

    Scope.Symbol bind(String name) {
        names.reserve(name);
        return scope.bind(name);
    }

    Reference reference(Token token, boolean shorthand) {
        String name = token.text();
        names.reserve(name);
        var ref = new Reference(token.start(), scope, name);
        if (typed) declarations.reference(ref);
        if (scope != null && declarations.hasQualifiedBindings()) {
            boolean call = in.is("(") || in.is("`") || in.is("<") || in.is("?.") && in.next().is("(");
            tree.replace(token.start(), token.end(), out -> {
                String target = ref.scope().qualifiedName(name, token.start());
                if (target.equals(name)) {
                    out.copy(token.start(), token.end());
                } else {
                    if (shorthand) target = name + ": " + target;
                    else if (call) target = "(0, " + target + ")";
                    out.anchored(target, token.start());
                }
            });
        }
        return ref;
    }

    void schemaCall(Member member, List<TypeRef> args, int start, int end) {
        int after = in.pos();
        tree.replace(member.property(), after, out -> {
            Reference ref = member.receiver();
            Scope.Symbol symbol = ref.scope().resolve(ref.name());
            if (symbol == null || !symbol.schema) {
                out.copy(member.property(), start);
                out.erase(start, end);
                out.copy(end, after);
                return;
            }
            if (args.size() != 1 || options.purpose() != CompileOptions.Purpose.USER_MODULE) {
                throw in.source.error(member.property(), "NEKO-1035", "Schema.of requires one data type in a user module");
            }
            String descriptor = new SchemaCompiler(in.source, member.property()).descriptor(ref.scope(), args.getFirst());
            if ((schemaCharacters -= descriptor.length()) < 0) {
                throw in.source.error(member.property(), "NEKO-1035",
                        "Schema output limit exceeded. Reuse an exported validator instead of repeating Schema.of<T>().");
            }
            out.anchored("fromDescriptor(" + descriptor + ")", member.property());
        });
    }

    /// Returns the expression only for a standalone expression statement.
    Value statement() {
        enter();
        try {
            if (in.eat(";")) return null;
            if (in.is("{")) { block(); return null; }
            if (declarations.statement()) return null;
            scope.runtime = true;
            switch (in.peek().text()) {
                case "if", "while", "with" -> {
                    boolean conditional = in.take().is("if");
                    condition();
                    statement();
                    if (conditional && in.eat("else")) statement();
                }
                case "do" -> {
                    in.take();
                    statement();
                    in.require("while");
                    condition();
                    in.eat(";");
                }
                case "for" -> forLoop();
                case "switch" -> {
                    in.take();
                    condition();
                    in.require("{");
                    scope = new Scope(scope, false);
                    while (!in.eat("}")) {
                        if (in.eat("case")) { expr.expression(); in.require(":"); }
                        else if (in.eat("default")) in.require(":");
                        else statement();
                    }
                    scope = scope.parent;
                }
                case "try" -> {
                    in.take();
                    block();
                    boolean caught = in.eat("catch");
                    if (caught) {
                        scope = new Scope(scope, false);
                        if (in.eat("(")) {
                            binding(scope);
                            annotation();
                            in.require(")");
                        }
                        block();
                        scope = scope.parent;
                    }
                    if (in.eat("finally")) block();
                    else if (!caught) throw in.error("Expected catch or finally");
                }
                case "throw", "return" -> {
                    boolean returns = in.take().is("return");
                    if (!returns && in.peek().newline()) throw in.error("Unexpected newline after throw");
                    if (!returns || !atBoundary()) {
                        Value result = expr.expression();
                        if (returns && checks != null) {
                            Scope fn = scope.functionScope();
                            if (fn.returns != null) checks.expect(fn, fn.returns, result);
                        }
                    }
                    endStatement();
                }
                case "break", "continue", "debugger" -> {
                    boolean label = !in.take().is("debugger");
                    if (label && !in.peek().newline() && in.peek().name()) in.take();
                    endStatement();
                }
                default -> {
                    if (in.peek().name() && in.next().is(":")) {
                        in.take();
                        in.take();
                        statement();
                    } else {
                        Value result = expr.expression();
                        endStatement();
                        return result;
                    }
                }
            }
            return null;
        } finally { leave(); }
    }

    boolean atBoundary() { return in.done() || in.is("}") || in.is(";") || in.peek().newline(); }

    void endStatement() {
        if (!in.eat(";") && !atBoundary()) throw in.error("Expected a statement boundary");
    }

    void block() {
        in.require("{");
        scope = new Scope(scope, false);
        while (!in.eat("}")) statement();
        scope = scope.parent;
    }

    private void condition() {
        in.require("(");
        expr.expression();
        in.require(")");
    }

    private void forLoop() {
        in.require("for");
        in.eat("await");
        in.require("(");
        scope = new Scope(scope, false);
        if (in.is("let") || in.is("const") || in.is("var")) declarations.variables(false, true);
        else if (!in.is(";")) expr.forInitializer();
        if (in.eat("in") || in.eat("of")) expr.expression();
        else {
            in.require(";");
            if (!in.is(";")) expr.expression();
            in.require(";");
            if (!in.is(")")) expr.expression();
        }
        in.require(")");
        statement();
        scope = scope.parent;
    }

    Token propertyName() {
        if (in.eat("[")) {
            expr.assignment();
            in.require("]");
            return null;
        }
        if (in.eat("#")) { in.name(); return null; }
        if (!in.peek().name() && !in.peek().string() && in.peek().kind() != EcmaScanner.Kind.NUMBER) {
            throw in.error("Expected a property name");
        }
        return in.take();
    }

    /// Binding patterns have their own grammar. A colon inside an object pattern renames a key.
    List<Token> binding(Scope owner) {
        enter();
        try {
            List<Token> result = new ArrayList<>();
            if (in.is("[") || in.is("{")) {
                boolean object = in.take().is("{");
                String close = object ? "}" : "]";
                while (!in.eat(close)) {
                    if (!object && in.eat(",")) continue;
                    if (in.eat("...") || !object) result.addAll(binding(owner));
                    else {
                        Token key = propertyName();
                        if (in.eat(":")) result.addAll(binding(owner));
                        else if (key != null && key.name()) result.add(key);
                        else throw in.error("Expected a binding for the property");
                    }
                    if (in.eat("=")) expr.assignment();
                    if (!in.eat(",")) { in.require(close); break; }
                }
            } else result.add(in.name());
            for (Token name : result) {
                names.reserve(name.text());
                owner.bind(name.text()).declared = true;
            }
            return result;
        } finally { leave(); }
    }

    TypeRef annotation() {
        if (!typed || !in.is(":")) return null;
        int start = in.take().start();
        TypeRef type = types.type();
        tree.erase(start, in.pos());
        return type;
    }

    void flag(String op) {
        if (typed && in.is(op)) {
            Token token = in.take();
            tree.erase(token.start(), token.end());
        }
    }

    private void generics() {
        if (typed && in.is("<")) {
            int start = in.start();
            for (String name : types.parameters()) scope.bindType(name, List.of(), new TypeRef.Opaque(start));
            tree.erase(start, in.pos());
        }
    }

    private record Parameters(List<Token> properties, List<TypeRef> types) {}

    private Parameters parameters(boolean constructor) {
        in.require("(");
        List<Token> properties = new ArrayList<>();
        List<TypeRef> signature = new ArrayList<>();
        while (!in.eat(")")) {
            int start = in.start();
            if (typed && in.is("this") && in.next().is(":")) {
                in.take();
                in.take();
                types.type();
                in.eat(",");
                tree.erase(start, in.pos());
                continue;
            }
            boolean rest = in.eat("...");
            if (typed && constructor) {
                while (MODIFIERS.contains(in.peek().text()) && in.next().name()) in.take();
                if (start < in.pos() && !rest) {
                    properties.add(in.peek());
                    tree.replace(start, in.start(), out -> {});
                }
            }
            boolean simple = in.peek().name();
            var params = binding(scope);
            boolean optional = typed && in.is("?");
            flag("?");
            TypeRef type = annotation();
            boolean defaults = in.eat("=");
            if (defaults) expr.assignment();
            if (simple && type != null) scope.bind(params.getFirst().text()).annotation = type;
            signature.add(simple && !optional && !defaults && !rest && type != null ? type : new TypeRef.Opaque(start));
            if (!in.eat(",")) { in.require(")"); break; }
        }
        return new Parameters(properties, List.copyOf(signature));
    }

    /// Probe parameter defaults with the real value grammar. The isolated scope
    /// and tree cannot publish imports, names, JSX helpers, or diagnostics. All
    /// probes share the token budget and the outcome for each opening parenthesis.
    boolean arrowParameters() {
        int start = in.start();
        Boolean known = arrowParameters.get(start);
        if (known != null) return known;
        int mark = in.pos();
        boolean valid;
        try {
            var probe = new EcmaParser(in, dialect, options, this);
            probe.parameters(false);
            probe.annotation();
            valid = in.is("=>") && !in.peek().newline();
        } catch (com.tkisor.nekojs.core.compiler.NekoCompileException mismatch) {
            valid = false;
        } finally {
            in.reset(mark);
        }
        arrowParameters.put(start, valid);
        return valid;
    }

    Value arrow() {
        int at = in.start();
        scope = new Scope(scope, true);
        boolean async = in.is("async") && !in.next().is("=>") && in.eat("async");
        generics();
        Parameters params = null;
        if (in.is("(")) params = parameters(false);
        else binding(scope);
        TypeRef returns = annotation();
        if (!async) scope.returns = returns;
        in.require("=>");
        if (in.is("{")) block();
        else expect(scope.returns, expr.assignment());
        Value value = !async && params != null && checks != null
                ? new FunctionValue(at, new Scope.Signature(scope, params.types(), returns)) : new Unknown(at);
        scope.parent.functionScope().superCalls += scope.superCalls;
        scope = scope.parent;
        return value;
    }

    Token function(boolean declaration, boolean async, boolean allowAnonymous) {
        in.require("function");
        boolean generator = in.eat("*");
        Token name = in.peek().name() ? in.take() : null;
        if (name == null && declaration && !allowAnonymous) throw in.error("Expected a function name");
        Scope.Symbol symbol = declaration && name != null ? bind(name.text()) : null;
        scope = new Scope(scope, true);
        if (name != null && !declaration) bind(name.text());
        generics();
        Parameters params = parameters(false);
        TypeRef returns = annotation();
        if (!async && !generator) scope.returns = returns;
        if (declaration && typed && !in.is("{") && atBoundary()) {
            if (symbol != null) symbol.overloaded = true;
            in.eat(";");
            scope = scope.parent;
            return null;
        }
        if (symbol != null) {
            symbol.overloaded |= symbol.declared;
            symbol.declared = true;
            if (!async && !generator) symbol.signature = new Scope.Signature(scope, params.types, returns);
        }
        block();
        scope = scope.parent;
        return name;
    }

    boolean memberFollows() {
        Token next = in.next();
        return next.name() || next.string() || next.is("#") || next.is("[") || next.is("*")
                || next.kind() == EcmaScanner.Kind.NUMBER;
    }

    Token classValue(boolean declaration, boolean allowAnonymous) {
        in.require("class");
        Token name = in.peek().name() && !in.is("extends") && !in.is("implements") ? in.take() : null;
        if (name == null && declaration && !allowAnonymous) throw in.error("Expected a class name");
        if (name != null && declaration) bind(name.text()).declared = true;
        scope = new Scope(scope, false);
        if (name != null) bind(name.text());
        generics();
        boolean derived = in.eat("extends");
        if (derived) expr.heritage();
        if (typed && in.is("implements")) {
            int start = in.take().start();
            do { types.type(); } while (in.eat(","));
            tree.erase(start, in.pos());
        }
        int body = in.require("{").end();
        int classMark = tree.mark();
        var parameterFields = new ArrayList<Token>();
        while (!in.eat("}")) {
            if (in.eat(";")) continue;
            int mark = tree.mark();
            int start = in.start();
            boolean elided = false;
            if (in.is("static") && in.next().is("{")) {
                in.take();
                block();
                continue;
            }
            boolean async = false;
            boolean isStatic = false;
            while (memberFollows()) {
                String modifier = in.peek().text();
                if (typed && (MODIFIERS.contains(modifier) || modifier.equals("abstract") || modifier.equals("declare"))) {
                    elided |= modifier.equals("abstract") || modifier.equals("declare");
                    flag(modifier);
                } else if (in.is("static") || in.is("get") || in.is("set") || in.is("async")) {
                    async |= in.is("async");
                    isStatic |= in.is("static");
                    in.take();
                } else break;
            }
            boolean generator = in.eat("*");
            Token key = propertyName();
            flag("?");
            flag("!");
            if (in.is("(") || typed && in.is("<")) {
                boolean constructor = !isStatic && key != null && key.is("constructor");
                parameterFields.addAll(method(constructor, derived, async || generator, start, mark));
            } else {
                TypeRef type = annotation();
                if (in.eat("=")) expect(type, expr.assignment());
                endStatement();
            }
            if (elided) {
                tree.discard(mark);
                tree.erase(start, in.pos());
            }
        }
        if (!parameterFields.isEmpty()) {
            // ESNext defines parameter fields before *all* instance fields, regardless
            // of where the constructor occurs. The assignments still belong in its body.
            var members = tree.region(classMark, body, in.pos());
            tree.replace(body, in.pos(), out -> {
                for (Token property : parameterFields) out.anchored(property.text() + "; ", property.start());
                members.print(out);
            });
        }
        scope = scope.parent;
        return name;
    }

    List<Token> method(boolean constructor, boolean derived, boolean deferred, int start, int mark) {
        scope = new Scope(scope, true);
        generics();
        Parameters params = parameters(constructor);
        TypeRef returns = annotation();
        if (!deferred) scope.returns = returns;
        List<Token> fields = List.of();
        if (typed && !in.is("{") && atBoundary()) {
            in.eat(";");
            tree.discard(mark);
            tree.erase(start, in.pos());
        } else if (params.properties.isEmpty()) block();
        else {
            fields = params.properties;
            constructorBody(derived, fields);
        }
        scope = scope.parent;
        return fields;
    }

    private void constructorBody(boolean derived, List<Token> properties) {
        int body = in.require("{").start();
        int insertion = derived ? -1 : in.pos();
        int insertionMark = tree.mark();
        boolean directives = !derived;
        while (!in.is("}")) {
            int directive = directives ? directiveEnd() : -1;
            boolean direct = in.is("super");
            Value statement = statement();
            directives = directive == in.pos();
            if (directives || derived && direct && statement instanceof Invocation call
                    && call.target() instanceof Reference ref && ref.name().equals("super")) {
                insertion = in.pos();
                insertionMark = tree.mark();
            }
        }
        if (derived && (insertion < 0 || scope.superCalls != 1)) {
            throw in.source.error(body, "Parameter properties require exactly one standalone top-level super() call");
        }
        in.take();
        int offset = insertion;
        var tail = tree.region(insertionMark, offset, in.pos());
        tree.replace(offset, in.pos(), out -> {
            if (offset != body + 1 && in.ch(offset - 1) != ';') out.synthetic(";");
            for (Token property : properties) {
                out.anchored(" this." + property.text() + " = " + property.text() + ";", property.start());
            }
            tail.print(out);
        });
    }
}
