package com.tkisor.nekojs.core.compiler.ecma;

import com.tkisor.nekojs.core.compiler.MappedWriter;
import com.tkisor.nekojs.core.compiler.ecma.EcmaScanner.Token;
import com.tkisor.nekojs.api.compiler.ScriptCompileResult;
import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.api.module.ModuleApi;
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
    final ResourceManagement resources;
    final Decorators decorators;
    final LocalChecks checks;
    EcmaModuleApi api;
    final List<Reference> commonJs = new ArrayList<>();
    final List<Member> invalidSchemaCalls = new ArrayList<>();
    Scope scope = new Scope(null, true);
    private final EcmaDialect dialect;
    private final Map<Integer, Boolean> arrowParameters;
    private int depth;
    private int module = -1;
    private int schemaCharacters = 4 << 20;
    private final List<AutoAccessor> accessors = new ArrayList<>();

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
        jsx = new JsxParser(this, probeFrom == null ? JsxPragmas.read(this) : probeFrom.jsx.pragmas);
        declarations = new Declarations(this);
        resources = new ResourceManagement(this);
        decorators = new Decorators(this);
        scope.async = options.modulesAllowed();
        checks = probeFrom == null && typed && options.checkTypes()
                ? new LocalChecks(scanner.source) : null;
    }

    ModuleApi describe() {
        api = new EcmaModuleApi(in);
        types.retainSignatures();
        parse();
        return api.finish(scope);
    }

    Scope typeScope() {
        parse();
        return scope;
    }

    private int parse() {
        int prefix = in.text.startsWith("\uFEFF") ? 1 : 0;
        if (in.text.startsWith("#!")) prefix = in.start();
        boolean directives = true;
        scope.beginList(depth + 1, prefix, tree.mark());
        while (!in.done()) {
            int end = directives ? directiveEnd() : -1;
            statement();
            if (in.pos() == end) prefix = end;
            else directives = false;
        }
        resources.finish(in.text.length());
        if (typed) declarations.validateBindings();
        declarations.validateModuleMode(module >= 0);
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
        return prefix;
    }

    ScriptCompileResult compile() {
        int prefix = parse();
        var body = tree.region(0, prefix, in.text.length());
        var findings = checks == null ? List.<ScriptCompileResult.Finding>of() : checks.finish();
        MappedWriter out = new MappedWriter(in.source);
        out.copy(0, prefix);
        jsx.prelude(out, prefix);
        resources.prelude(out);
        decorators.prelude(out);
        for (var field : accessors) field.prepare(names, out);
        body.print(out);
        // Ambient and type-only declarations can disappear from the emitted text.
        // A CommonJS script can still use them to describe its own exports.
        boolean esModule = options.modulesAllowed() && declarations.hasModuleDeclaration()
                && commonJs.stream().noneMatch(ref -> ref.scope().resolve(ref.name()) == null);
        return out.finish(findings, esModule);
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
    void beginStatements() { scope.beginList(depth + 1, in.pos(), tree.mark()); }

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
            tree.replace(token.start(), token.end(), out -> {
                String target = ref.scope().qualifiedName(name, token.start());
                if (target.equals(name)) {
                    out.copy(token.start(), token.end());
                } else {
                    if (shorthand) target = name + ": " + target;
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

    /// Returns the expression for a standalone expression or an explicit return statement.
    Value statement() {
        enter();
        try {
            if (in.eat(";")) return null;
            if (in.is("{")) { scope.runtime = true; block(); return null; }
            if (typed && (in.is("using") || in.is("await")) && resources.starts()) {
                resources.declare(in.start(), depth);
                return null;
            }
            if (declarations.statement()) return null;
            scope.runtime = true;
            switch (in.peek().text()) {
                case "if", "while", "with" -> {
                    Token token = in.take();
                    Value test = condition();
                    branch(token.is("with") ? null : test, true);
                    if (token.is("if") && in.eat("else")) branch(test, false);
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
                    Value result = null;
                    if (!returns || !atBoundary()) {
                        result = expr.expression();
                        if (returns && checks != null) {
                            Scope fn = scope.functionScope();
                            if (fn.returns != null) checks.expect(fn, fn.returns, result);
                        }
                    }
                    endStatement();
                    return returns ? result : null;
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

    /// Only a single, direct return can supply an implicit result type. Conditional paths,
    /// nested scopes, and fallthrough are intentionally left to explicit annotations.
    Value block() { return block(false); }

    private Value block(boolean functionBody) {
        in.require("{");
        scope = new Scope(scope, false);
        scope.body = functionBody;
        beginStatements();
        Value direct = null;
        if (api != null && in.is("return")) {
            Value value = statement();
            if (in.is("}")) direct = value;
        }
        boolean directives = functionBody;
        while (!in.is("}")) {
            int end = directives ? directiveEnd() : -1;
            statement();
            directives = in.pos() == end;
            if (directives) scope.beginList(depth + 1, end, tree.mark());
        }
        resources.finish(in.start());
        in.take();
        scope = scope.parent;
        return direct;
    }

    private void branch(Value test, boolean positive) {
        if (checks == null || !(test instanceof Guard guard) || guard.positive() != positive) {
            statement();
            return;
        }
        checks.enter(guard);
        try { statement(); } finally { checks.leave(); }
    }

    private Value condition() {
        in.require("(");
        Value value = expr.expression();
        in.require(")");
        return value;
    }

    private void forLoop() {
        int start = in.require("for").start();
        int mark = tree.mark();
        in.eat("await");
        in.require("(");
        scope = new Scope(scope, false);
        if (typed && (in.is("using") || in.is("await")) && !in.next().is("of") && resources.starts()) {
            resources.loop(start, mark);
        } else if (in.is("let") || in.is("const") || in.is("var")) declarations.variables(false, true, in.start(), false);
        else if (!in.is(";")) expr.forInitializer();
        if (in.eat("in") || in.eat("of")) expr.expression();
        else {
            in.require(";");
            if (!in.is(";")) expr.expression();
            in.require(";");
            if (!in.is(")")) expr.expression();
        }
        in.require(")");
        resources.loopBody();
        statement();
        resources.finish(in.pos());
        scope = scope.parent;
    }

    Token propertyName() {
        if (in.eat("[")) {
            Token key = in.peek();
            boolean literal = api != null && (key.string() || key.kind() == EcmaScanner.Kind.NUMBER)
                    && in.next().is("]");
            expr.assignment();
            in.require("]");
            return literal ? key : null;
        }
        if (in.eat("#")) { names.reserve(in.name().text()); return null; }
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

    private List<String> generics() {
        if (typed && in.is("<")) {
            int start = in.start();
            var params = types.parameters(null, checks == null ? null : (scope.constraints = new HashMap<>()));
            for (String name : params) scope.bindType(name, List.of(), new TypeRef.Opaque(start));
            tree.erase(start, in.pos());
            return params;
        }
        return List.of();
    }

    private record Parameters(List<Token> properties, List<TypeRef.Parameter> parameters,
                              List<TypeRef.Field> fields) {}

    private Parameters parameters(boolean constructor) {
        in.require("(");
        List<Token> properties = new ArrayList<>();
        List<TypeRef.Parameter> signature = new ArrayList<>();
        List<TypeRef.Field> fields = api == null ? null : new ArrayList<>();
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
            boolean property = false;
            boolean readonly = false;
            boolean hidden = false;
            if (typed && constructor) {
                while (MODIFIERS.contains(in.peek().text()) && in.next().name()) {
                    readonly |= in.is("readonly");
                    hidden |= in.is("private") || in.is("protected");
                    in.take();
                }
                if (start < in.pos() && !rest) {
                    property = !hidden;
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
            Value defaultValue = defaults ? expr.assignment() : null;
            if (api != null || checks != null) {
                String param = simple ? params.getFirst().text() : "arg" + signature.size();
                TypeRef ref = type == null ? EcmaModuleApi.inferred(defaultValue, start) : type;
                signature.add(new TypeRef.Parameter(param, ref, optional || defaults, rest));
                if (fields != null && property && simple) fields.add(new TypeRef.Field(start, param, ref, optional, readonly));
            }
            if (simple && type != null) scope.bind(params.getFirst().text()).annotate(scope, type);
            if (!in.eat(",")) { in.require(")"); break; }
        }
        return new Parameters(properties, List.copyOf(signature), fields);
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
        } catch (com.tkisor.nekojs.api.compiler.NekoCompileException mismatch) {
            valid = false;
        } finally {
            in.reset(mark);
        }
        arrowParameters.put(start, valid);
        return valid;
    }

    Value arrow(boolean noIn) {
        int at = in.start();
        scope = new Scope(scope, true);
        boolean async = in.is("async") && !in.next().is("=>") && in.eat("async");
        scope.async = async;
        var generics = generics();
        Parameters params = null;
        List<Token> single = null;
        if (in.is("(")) params = parameters(false);
        else single = binding(scope);
        int annotation = in.pos();
        int mark = tree.mark();
        TypeRef returns = annotation();
        if (returns != null && in.text.substring(annotation, in.pos()).lines().count() > 1) {
            // A line terminator between the parameters and the arrow is forbidden.
            tree.discard(mark);
            tree.replace(annotation, in.pos(), out -> out.synthetic(" "));
        }
        if (!async) scope.returns = returns;
        in.require("=>");
        Value result;
        if (in.is("{")) result = block(true);
        else {
            result = expr.assignment(noIn);
            expect(scope.returns, result);
        }
        Value value = new Unknown(at);
        if (api != null || checks != null) {
            var parameters = params != null ? params.parameters()
                    : List.of(new TypeRef.Parameter(single.getFirst().text(), new TypeRef.Opaque(at), false, false));
            value = api != null
                    ? new Typed(at, scope, new TypeRef.Callable(at, generics, parameters, returns), async ? null : result)
                    : new FunctionValue(at, new Scope.Signature(at, scope, generics, parameters));
        }
        scope.parent.functionScope().superCalls += scope.superCalls;
        scope = scope.parent;
        return value;
    }

    record ParsedFunction(Token name, Typed value, boolean overload) {}

    ParsedFunction function(boolean declaration, boolean async, boolean allowAnonymous) {
        int start = in.require("function").start();
        boolean generator = in.eat("*");
        Token name = in.peek().name() ? in.take() : null;
        if (name == null && declaration && !allowAnonymous) throw in.error("Expected a function name");
        Scope.Symbol symbol = declaration && name != null ? bind(name.text()) : null;
        scope = new Scope(scope, true);
        scope.async = async;
        if (name != null && !declaration) bind(name.text());
        var generic = generics();
        Parameters params = parameters(false);
        TypeRef returns = annotation();
        var signature = api == null ? null : new TypeRef.Callable(start, generic, params.parameters(), returns);
        if (!async && !generator) scope.returns = returns;
        if (declaration && typed && !in.is("{") && atBoundary()) {
            if (symbol != null && checks != null) symbol.overload(new Scope.Signature(start, scope, generic, params.parameters));
            in.eat(";");
            var value = api == null ? null : new Typed(start, scope, signature);
            scope = scope.parent;
            return new ParsedFunction(name, value, true);
        }
        if (symbol != null) {
            if (checks != null) {
                symbol.signature = symbol.declared ? null : new Scope.Signature(start, scope, generic, params.parameters);
            }
            symbol.declared = true;
        }
        Value result = block(true);
        var value = api == null ? null : new Typed(start, scope, signature, async || generator ? null : result);
        scope = scope.parent;
        return new ParsedFunction(name, value, false);
    }

    boolean memberFollows() {
        Token next = in.next();
        return next.name() || next.string() || next.is("#") || next.is("[") || next.is("*")
                || next.kind() == EcmaScanner.Kind.NUMBER;
    }

    private boolean indexSignature() {
        int mark = in.pos();
        in.take();
        in.take();
        boolean signature = in.is(":");
        in.reset(mark);
        return signature;
    }

    record ParsedClass(Token name, Constructed value) {}

    ParsedClass classValue(boolean declaration, boolean publish, boolean defaultExport, Decorators.ListAt annotations,
                           int outerMark, int outerStart) {
        int definitionMark = tree.mark();
        var decoration = decorators.new ClassPlan(annotations);
        int at = in.require("class").start();
        Token name = in.peek().name() && !in.is("extends") && !in.is("implements") ? in.take() : null;
        if (name == null && declaration && !defaultExport) throw in.error("Expected a class name");
        if (name != null && declaration) bind(name.text()).declared = true;
        scope = new Scope(scope, false);
        if (name != null) bind(name.text());
        var generic = generics();
        var description = api != null && name != null ? new EcmaModuleApi.ClassDescription() : null;
        boolean derived = in.eat("extends");
        // Only plain data classes have a closed instance shape. Other classes
        // still bind their type name and shadow imports, builtins and outer aliases.
        List<TypeRef.Field> data = typed && api == null && name != null && declaration && !derived
                ? new ArrayList<>() : null;
        if (derived) {
            int mark = tree.mark(), start = in.start();
            expr.heritage();
            decoration.heritage(mark, start, in.pos());
        }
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
            var decoratorsHere = decorators.read();
            if (decoratorsHere != null) tree.erase(decoratorsHere.at(), in.pos());
            int mark = tree.mark();
            int start = in.start();
            boolean elided = false;
            if (in.is("static") && in.next().is("{")) {
                if (decoratorsHere != null) throw decorators.unsupported(decoratorsHere);
                in.take();
                scope = new Scope(scope, true);
                block();
                scope = scope.parent;
                continue;
            }
            boolean async = false;
            boolean isStatic = false;
            boolean hidden = false;
            boolean readonly = false;
            boolean getter = false;
            boolean setter = false;
            while (memberFollows() && (!in.next().newline() || in.is("static") || in.is("get") || in.is("set"))) {
                String modifier = in.peek().text();
                if (typed && (MODIFIERS.contains(modifier) || modifier.equals("abstract") || modifier.equals("declare"))) {
                    elided |= modifier.equals("abstract") || modifier.equals("declare");
                    hidden |= modifier.equals("private") || modifier.equals("protected");
                    readonly |= modifier.equals("readonly");
                    flag(modifier);
                } else if (in.is("static") || in.is("get") || in.is("set") || in.is("async")) {
                    async |= in.is("async");
                    isStatic |= in.is("static");
                    getter |= in.is("get");
                    setter |= in.is("set");
                    in.take();
                } else break;
            }
            if (typed && in.is("[") && in.next().name() && indexSignature()) {
                if (decoratorsHere != null) throw decorators.unsupported(decoratorsHere);
                if (!isStatic) data = null;
                types.balanced("[", "]");
                in.require(":");
                types.type();
                endStatement();
                tree.discard(mark);
                tree.erase(start, in.pos());
                continue;
            }
            boolean accessor = typed && in.is("accessor") && !in.next().newline() && memberFollows() && in.eat("accessor");
            boolean generator = in.eat("*");
            if (accessor && (generator || async || getter || setter)) throw in.error("Expected an accessor field");
            int keyMark = tree.mark();
            int keyStart = in.start();
            boolean computed = in.is("[");
            Token key = propertyName();
            if (decoratorsHere != null && (elided || computed || key == null)) {
                throw decorators.unsupported(decoratorsHere);
            }
            int keyEnd = in.pos();
            var accessorKey = accessor ? tree.region(keyMark, computed ? keyStart + 1 : keyStart,
                    computed ? keyEnd - 1 : keyEnd) : null;
            boolean visible = description != null && !hidden && key != null && !setter;
            if (!isStatic && (hidden || key == null || elided || accessor)) data = null;
            boolean optional = typed && in.is("?");
            flag("?");
            flag("!");
            if (in.is("(") || typed && in.is("<")) {
                if (accessor) throw in.source.error(keyStart, "An accessor field cannot be a method");
                boolean constructor = !isStatic && key != null && "constructor".equals(Literals.string(key));
                var method = method(constructor, derived, async, generator, start, mark);
                if (decoratorsHere != null) {
                    if (constructor || method.overload()) throw decorators.unsupported(decoratorsHere);
                    decoration.member(decoratorsHere, Literals.string(key),
                            getter ? "getter" : setter ? "setter" : "method", isStatic);
                }
                parameterFields.addAll(method.properties());
                if (!isStatic && (!constructor || !method.properties().isEmpty())) data = null;
                if (visible) {
                    if (constructor) description.constructor(method);
                    else {
                        TypeRef type = EcmaModuleApi.result(getter ? method.signature().returns() : method.signature(),
                                method.directReturn());
                        description.field(new TypeRef.Field(start, Literals.string(key), type, optional,
                                getter || readonly, isStatic), method.overload());
                    }
                }
            } else {
                TypeRef type = annotation();
                boolean initialized = in.eat("=");
                int expressionMark = tree.mark(), expressionStart = in.pos();
                Value initializer = initialized ? expr.assignment() : null;
                int fieldIndex = -1;
                if (decoratorsHere != null) {
                    fieldIndex = decoration.member(decoratorsHere, Literals.string(key),
                            accessor ? "accessor" : "field", isStatic);
                    decoration.fieldValue(fieldIndex, expressionMark, expressionStart, initialized);
                }
                if (initializer != null) expect(type, initializer);
                if (data != null && !isStatic) {
                    TypeRef field = type == null ? EcmaModuleApi.inferred(initializer, start) : type;
                    data.add(new TypeRef.Field(start, Literals.string(key), field, optional, readonly));
                }
                if (visible) {
                    if (type == null) type = EcmaModuleApi.inferred(initializer, start);
                    description.field(new TypeRef.Field(start, Literals.string(key), type, optional, readonly, isStatic), false);
                }
                int fieldEnd = in.pos();
                endStatement();
                if (accessor && !elided) {
                    var field = new AutoAccessor(start, accessorKey, tree.region(keyMark, keyEnd, fieldEnd),
                            computed, isStatic, name == null ? null : name.text());
                    accessors.add(field);
                    tree.discard(mark);
                    tree.replace(start, in.pos(), field);
                }
                if (fieldIndex >= 0) decoration.afterField(fieldIndex, isStatic);
            }
            if (elided) {
                tree.discard(mark);
                tree.erase(start, in.pos());
            }
        }
        if (!parameterFields.isEmpty() || decoration.active()) {
            // ESNext defines parameter fields before *all* instance fields, regardless
            // of where the constructor occurs. The assignments still belong in its body.
            var members = tree.region(classMark, body, in.pos());
            tree.replace(body, in.pos(), out -> {
                if (decoration.active()) decoration.setup(out);
                for (Token property : parameterFields) out.anchored(property.text() + "; ", property.start());
                members.print(out);
            });
        }
        if (decoration.active()) {
            decoration.emit(outerStart, outerMark, at, definitionMark, name, declaration, publish, defaultExport);
        }
        scope = scope.parent;
        if (typed && name != null && declaration && description == null) {
            TypeRef type = data == null || data.isEmpty() ? new TypeRef.Opaque(at) : new TypeRef.Shape(at, data);
            scope.bindType(name.text(), generic, type);
        }
        var value = description == null ? null : description.finish(at, scope, name.text(), generic);
        return new ParsedClass(name, value);
    }

    record ParsedMethod(List<Token> properties, List<TypeRef.Field> fields, TypeRef.Callable signature,
                        boolean overload, Value directReturn) {}

    ParsedMethod method(boolean constructor, boolean derived, boolean async, boolean generator, int start, int mark) {
        scope = new Scope(scope, true);
        scope.async = async;
        boolean deferred = async || generator;
        var generic = generics();
        Parameters params = parameters(constructor);
        TypeRef returns = annotation();
        var signature = api == null ? null : new TypeRef.Callable(start, generic, params.parameters(), returns);
        if (!deferred) scope.returns = returns;
        List<Token> fields = List.of();
        Value result = null;
        boolean overload = typed && !in.is("{") && atBoundary();
        if (overload) {
            in.eat(";");
            tree.discard(mark);
            tree.erase(start, in.pos());
        } else if (params.properties.isEmpty()) result = block(true);
        else {
            fields = params.properties;
            constructorBody(derived, fields);
        }
        scope = scope.parent;
        return new ParsedMethod(fields, params.fields(), signature, overload, deferred ? null : result);
    }

    private void constructorBody(boolean derived, List<Token> properties) {
        int body = in.require("{").start();
        scope = new Scope(scope, false);
        scope.body = true;
        beginStatements();
        int insertion = derived ? -1 : in.pos();
        int insertionMark = tree.mark();
        boolean directives = !derived;
        while (!in.is("}")) {
            int directive = directives ? directiveEnd() : -1;
            boolean direct = in.is("super") || in.is("(");
            Value statement = statement();
            directives = directive == in.pos();
            if (directives) scope.beginList(depth + 1, in.pos(), tree.mark());
            if (directives || derived && direct && statement instanceof Invocation call
                    && call.target() instanceof Reference ref && ref.name().equals("super")) {
                insertion = in.pos();
                insertionMark = tree.mark();
            }
        }
        if (derived && (insertion < 0 || scope.parent.superCalls != 1)) {
            throw in.source.error(body, "Parameter properties require exactly one standalone top-level super() call");
        }
        int offset = insertion;
        var tail = tree.region(insertionMark, offset, in.start());
        tree.replace(offset, in.start(), out -> {
            if (offset != body + 1 && in.ch(offset - 1) != ';') out.synthetic(";");
            for (Token property : properties) {
                out.anchored(" this." + property.text() + " = " + property.text() + ";", property.start());
            }
            tail.print(out);
        });
        resources.finish(in.start());
        in.take();
        scope = scope.parent;
    }
}
