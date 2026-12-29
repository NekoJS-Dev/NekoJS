package com.tkisor.nekojs.core.compiler.python;

import com.tkisor.nekojs.api.compiler.NekoCompileException;
import com.tkisor.nekojs.core.compiler.python.ast.PythonNode;
import com.tkisor.nekojs.core.compiler.python.ast.PythonNode.Param;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/// Recursive-descent parser for the supported Python subset. Builds a [PythonNode] tree from [PythonLexer] tokens.
final class PythonParser {

    private static final Set<String> KEYWORDS = Set.of(
            "False", "None", "True", "and", "as", "assert", "async", "await", "break", "class",
            "continue", "def", "del", "elif", "else", "except", "finally", "for", "from", "global",
            "if", "import", "in", "is", "lambda", "nonlocal", "not", "or", "pass", "raise", "return",
            "try", "while", "with", "yield");
    private final List<PythonToken> tokens;
    private int pos = 0;
    private int depth;

    private void enter() {
        if (++depth > 168) throw error("syntax nesting limit exceeded");
    }

    /// Per-function generator flag (top of stack = innermost function). Set when a yield is parsed.
    private boolean async;
    private final Deque<boolean[]> fnGen = new ArrayDeque<>();

    private final PythonOrigins origins;

    PythonParser(List<PythonToken> tokens, PythonOrigins origins) {
        this.tokens = tokens;
        this.origins = origins;
    }

    PythonNode interpolation(String text, PythonOrigins positions) {
        var nested = new PythonParser(PythonLexer.tokenizeInterpolation(text), positions);
        nested.depth = depth;
        nested.async = async;
        if (!fnGen.isEmpty()) nested.fnGen.push(fnGen.peek());
        return nested.parseInterpolation();
    }

    private <T> T mark(T node, PythonToken start) {
        return mark(node, start, start);
    }

    private <T> T mark(T node, PythonToken start, PythonToken anchor) {
        return origins.mark(node, start.start(), anchor.start(), tokens.get(Math.max(0, pos - 1)).end());
    }

    PythonNode.Module parseModule() {
        List<PythonNode> body = parseStatements();
        expect(PythonToken.Type.EOF, "EOF");
        return new PythonNode.Module(body);
    }

    // ---- statements ----

    private List<PythonNode> parseStatements() {
        enter();
        try {
            List<PythonNode> out = new ArrayList<>();
            skipNewlines();
            while (!at(PythonToken.Type.EOF) && !at(PythonToken.Type.DEDENT)) {
                PythonToken start = peek();
                if (atOp("@")) {
                    List<PythonNode> decorators = parseDecorators();
                    if (!peek().isKw("def") && !peek().isKw("class") && !peek().isKw("async")) {
                        throw error("decorator must precede 'def' or 'class' but found '" + peek().text() + "'");
                    }
                    out.add(mark(parseCompound(decorators), start));
                } else if (isCompoundKw()) {
                    out.add(mark(parseCompound(List.of()), start));
                } else {
                    out.addAll(parseSimpleList());
                }
                skipNewlines();
            }
            return out;
        } finally { depth--; }
    }

    private List<PythonNode> parseDecorators() {
        List<PythonNode> decorators = new ArrayList<>();
        while (matchOp("@")) {
            decorators.add(parseTest());
            expect(PythonToken.Type.NEWLINE, "NEWLINE after decorator");
            skipNewlines();
        }
        return decorators;
    }

    private PythonNode parseCompound(List<PythonNode> decorators) {
        String kw = peek().text();
        return switch (kw) {
            case "async" -> {
                advance();
                if (peek().isKw("def")) yield parseFunctionDef(decorators, true);
                if (!async || !decorators.isEmpty()) throw error("async loop or context requires an async function");
                if (peek().isKw("with")) yield parseWith(true);
                if (peek().isKw("for")) yield parseFor(true);
                throw error("expected def, with or for after async");
            }
            case "def" -> parseFunctionDef(decorators, false);
            case "class" -> parseClassDef(decorators);
            case "if" -> parseIf();
            case "for" -> parseFor(false);
            case "while" -> parseWhile();
            case "try" -> parseTry();
            case "with" -> parseWith(false);
            case "match" -> parseMatch();
            default -> throw error("unexpected compound keyword '" + kw + "'");
        };
    }

    private PythonNode parseFunctionDef(List<PythonNode> decorators, boolean asynchronous) {
        expectKw("def");
        String name = expectName();
        var types = parseTypeParameters();
        expectOp("(");
        List<Param> params = parseParams(")");
        expectOp(")");
        PythonNode returns = matchOp("->") ? annotation() : null;
        expectOp(":");
        boolean outer = async;
        async = asynchronous;
        fnGen.push(new boolean[]{false});
        List<PythonNode> body = parseSuite();
        boolean isGenerator = fnGen.pop()[0];
        async = outer;
        return new PythonNode.FunctionDef(name, types, params, body, decorators, isGenerator, asynchronous, returns);
    }

    private PythonNode parseClassDef(List<PythonNode> decorators) {
        expectKw("class");
        String name = expectName();
        var types = parseTypeParameters();
        var bases = new ArrayList<PythonNode>();
        if (matchOp("(")) {
            while (!atOp(")")) {
                bases.add(parseTest());
                if (!matchOp(",")) break;
            }
            expectOp(")");
        }
        expectOp(":");
        List<PythonNode> body = parseSuite();
        return new PythonNode.ClassDef(name, types, bases, body, decorators);
    }

    private PythonNode parseIf() {
        enter();
        try {
            if (!matchKw("elif")) expectKw("if");
            PythonNode cond = parseNamedExpression();
            expectOp(":");
            List<PythonNode> thenBody = parseSuite();
            List<PythonNode> elseBody = new ArrayList<>();
            if (peek().isKw("elif")) {
                PythonToken elif = peek();
                PythonNode nested = parseIf();
                // The synthetic nested `if` bypasses parseStatements, so map it to the `elif` line here.
                mark(nested, elif);
                elseBody.add(nested);
            } else if (matchKw("else")) {
                expectOp(":");
                elseBody.addAll(parseSuite());
            }
            return new PythonNode.If(cond, thenBody, elseBody);
        } finally { depth--; }
    }

    private PythonNode parseFor(boolean asynchronous) {
        expectKw("for");
        PythonNode target = parseTargetList();
        expectKw("in");
        PythonNode iter = parseTestList();
        expectOp(":");
        List<PythonNode> body = parseSuite();
        List<PythonNode> elseBody = List.of();
        if (matchKw("else")) { expectOp(":"); elseBody = parseSuite(); }
        return new PythonNode.For(target, iter, body, elseBody, asynchronous);
    }

    private PythonNode parseWhile() {
        expectKw("while");
        PythonNode cond = parseNamedExpression();
        expectOp(":");
        List<PythonNode> body = parseSuite();
        List<PythonNode> elseBody = List.of();
        if (matchKw("else")) { expectOp(":"); elseBody = parseSuite(); }
        return new PythonNode.While(cond, body, elseBody);
    }

    private boolean groupedWith() {
        int level = 0;
        for (int i = pos; i < tokens.size(); ++i) {
            PythonToken token = tokens.get(i);
            if (token.isOp("(")) level++;
            if (token.isOp(")") && --level == 0) return tokens.get(i + 1).isOp(":");
        }
        return false;
    }

    private PythonNode parseWith(boolean asynchronous) {
        expectKw("with");
        boolean grouped = atOp("(") && groupedWith();
        if (grouped) advance();
        List<PythonNode.WithItem> items = new ArrayList<>();
        while (true) {
            // Each extra item is a nested cleanup scope, including in single-line suites.
            if (!items.isEmpty()) enter();
            PythonNode ctx = parseTest();
            // 'as' binds a single target (a name or a parenthesised tuple); NOT a comma-list,
            // so the comma separating with-items is left for the loop below to consume.
            PythonNode target = matchKw("as") ? parseUnary() : null;
            items.add(new PythonNode.WithItem(ctx, target));
            if (!matchOp(",")) break;
            if (grouped && atOp(")")) break;
            if (atOp(":")) throw error("trailing comma requires parenthesized context managers");
        }
        if (grouped) expectOp(")");
        expectOp(":");
        List<PythonNode> body = parseSuite();
        depth -= items.size() - 1;
        return new PythonNode.With(items, body, asynchronous);
    }

    private PythonNode parseMatch() {
        expectKw("match");
        PythonNode subject = parseTestList();
        expectOp(":");
        expect(PythonToken.Type.NEWLINE, "NEWLINE after 'match subject:'");
        expect(PythonToken.Type.INDENT, "INDENT to open a match body");
        List<PythonNode.MatchCase> cases = new ArrayList<>();
        skipNewlines();
        while (peek().isKw("case")) {
            PythonToken start = advance();
            PythonNode.Pattern pattern = parseCasePattern();
            PythonNode guard = matchKw("if") ? parseNamedExpression() : null;
            expectOp(":");
            List<PythonNode> body = parseSuite();
            cases.add(mark(new PythonNode.MatchCase(pattern, guard, body), start));
            skipNewlines();
            if (guard == null && irrefutable(pattern) && peek().isKw("case")) {
                throw error("unreachable case following an irrefutable pattern");
            }
        }
        if (cases.isEmpty()) throw error("expected a case in match");
        expect(PythonToken.Type.DEDENT, "DEDENT to close 'match'");
        return new PythonNode.Match(subject, cases);
    }

    private PythonNode.Pattern parseCasePattern() {
        var elements = new ArrayList<PythonNode.Pattern>();
        String starName = null;
        int star = -1;
        boolean sequence = false;
        while (true) {
            if (matchOp("*")) {
                if (star >= 0) throw error("multiple starred targets in a sequence pattern");
                star = elements.size();
                starName = expectName();
            } else {
                elements.add(parsePattern());
            }
            if (!matchOp(",")) break;
            sequence = true;
            if (atOp(":") || peek().isKw("if")) break;
        }
        if (sequence) return new PythonNode.SequencePat(elements, starName, star);
        if (star >= 0) throw error("starred pattern requires a sequence");
        return elements.getFirst();
    }

    private boolean irrefutable(PythonNode.Pattern pattern) {
        return pattern instanceof PythonNode.AsPat as && irrefutable(as.inner())
                || pattern instanceof PythonNode.CapturePat
                || pattern instanceof PythonNode.OrPat or && or.alts().stream().anyMatch(this::irrefutable);
    }

    /// pattern ::= closed ('|' closed)* ['as' name]
    private PythonNode.Pattern parsePattern() {
        enter();
        try {
            PythonNode.Pattern first = parsePatternAtom();
            if (atOp("|")) {
                List<PythonNode.Pattern> alts = new ArrayList<>(List.of(first));
                while (matchOp("|")) {
                    if (irrefutable(alts.getLast())) throw error("unreachable pattern alternative");
                    alts.add(parsePatternAtom());
                }
                first = new PythonNode.OrPat(alts);
            }
            if (!matchKw("as")) return first;
            var name = expectName();
            if (name.equals("_")) throw error("an as pattern needs a capture name");
            return new PythonNode.AsPat(first, name);
        } finally { depth--; }
    }

    private PythonNode.Pattern parsePatternAtom() {
        if (atOp("[") || atOp("(")) return parseSequencePattern();
        if (atOp("{")) return parseMappingPattern();
        PythonToken t = peek();
        if (at(PythonToken.Type.STRING)) {
            var text = new StringBuilder();
            while (at(PythonToken.Type.STRING)) text.append(advance().text());
            return new PythonNode.LiteralPat(new PythonNode.StrLit(text.toString()));
        }
        if (t.type() == PythonToken.Type.INT || t.type() == PythonToken.Type.FLOAT) {
            advance();
            return new PythonNode.LiteralPat(literalTokenToNode(t));
        }
        if (t.isKw("True") || t.isKw("False") || t.isKw("None")) {
            advance();
            return new PythonNode.LiteralPat("True".equals(t.text()) ? new PythonNode.BoolLit(true)
                    : "False".equals(t.text()) ? new PythonNode.BoolLit(false) : new PythonNode.NoneLit());
        }
        if (atOp("-")) {
            String op = advance().text();
            PythonToken num = peek();
            if (num.type() != PythonToken.Type.INT && num.type() != PythonToken.Type.FLOAT) {
                throw error("expected a number after '" + op + "' in a pattern");
            }
            advance();
            return new PythonNode.LiteralPat(new PythonNode.Unary(op, literalTokenToNode(num)));
        }
        if (t.type() == PythonToken.Type.NAME) {
            StringBuilder name = new StringBuilder(expectName());
            while (matchOp(".")) name.append('.').append(expectName());
            if (atOp("(")) return parseClassPatternRest(name.toString());
            if (name.indexOf(".") >= 0) {
                String[] parts = name.toString().split("\\.");
                PythonNode value = new PythonNode.Name(parts[0]);
                for (int i = 1; i < parts.length; ++i) value = new PythonNode.Attribute(value, parts[i]);
                return new PythonNode.LiteralPat(value);
            }
            return new PythonNode.CapturePat(name.toString());   // bare name → capture (incl. "_" wildcard)
        }
        throw error("invalid pattern, found '" + t.text() + "'");
    }

    private PythonNode.Pattern parseSequencePattern() {
        boolean group = matchOp("(");
        if (!group) expectOp("[");
        String close = group ? ")" : "]";
        boolean comma = false;
        List<PythonNode.Pattern> elements = new ArrayList<>();
        String starName = null;
        int starIndex = -1;
        if (!atOp(close)) {
            while (true) {
                if (matchOp("*")) {
                    if (starName != null) throw error("Multiple star captures in a sequence pattern");
                    starName = expectName();
                    starIndex = elements.size();
                }
                else elements.add(parsePattern());
                if (!matchOp(",")) break;
                comma = true;
                if (atOp(close)) break;
            }
        }
        expectOp(close);
        if (group && !comma && elements.size() == 1 && starIndex < 0) return elements.getFirst();
        return new PythonNode.SequencePat(elements, starName, starIndex);
    }

    private PythonNode.Pattern parseMappingPattern() {
        expectOp("{");
        List<PythonNode> keys = new ArrayList<>();
        List<PythonNode.Pattern> values = new ArrayList<>();
        String restName = null;
        if (!atOp("}")) {
            while (true) {
                if (restName != null) throw error("The rest capture must be last in a mapping pattern");
                if (matchOp("**")) {
                    restName = expectName();
                    if (restName.equals("_")) throw error("The rest capture needs a name");
                }
                else {
                    if (!(parsePatternAtom() instanceof PythonNode.LiteralPat key)) {
                        throw error("expected a literal or dotted mapping pattern key");
                    }
                    keys.add(key.value());
                    expectOp(":");
                    values.add(parsePattern());
                }
                if (!matchOp(",")) break;
                if (atOp("}")) break;
            }
        }
        expectOp("}");
        return new PythonNode.MappingPat(keys, values, restName);
    }

    private PythonNode.Pattern parseClassPatternRest(String className) {
        expectOp("(");
        List<PythonNode.Pattern> positional = new ArrayList<>();
        Map<String, PythonNode.Pattern> keyword = new LinkedHashMap<>();
        if (!atOp(")")) {
            while (true) {
                if (peek().type() == PythonToken.Type.NAME && pos + 1 < tokens.size()
                        && tokens.get(pos + 1).isOp("=")) {
                    String k = expectName();
                    advance(); // '='
                    if (keyword.containsKey(k)) throw error("Duplicate class pattern keyword '" + k + "'");
                    keyword.put(k, parsePattern());
                } else {
                    if (!keyword.isEmpty()) throw error("positional pattern follows keyword pattern");
                    positional.add(parsePattern());
                }
                if (!matchOp(",")) break;
                if (atOp(")")) break;
            }
        }
        expectOp(")");
        int dot = className.indexOf('.');
        String root = dot < 0 ? className : className.substring(0, dot);
        return new PythonNode.ClassPat(new PythonNode.Name(root), className.substring(root.length()), positional, keyword);
    }

    private PythonNode literalTokenToNode(PythonToken t) {
        return switch (t.type()) {
            case INT -> new PythonNode.IntLit(new java.math.BigInteger(t.text()));
            case FLOAT -> new PythonNode.FloatLit(parseFloatLiteral(t));
            case STRING -> new PythonNode.StrLit(t.text());
            default -> throw error("not a literal token: " + t.text());
        };
    }

    private double parseFloatLiteral(PythonToken t) {
        try {
            return Double.parseDouble(t.text());
        } catch (NumberFormatException e) {
            throw error("invalid float literal '" + t.text() + "'");
        }
    }

    private PythonNode parseTry() {
        expectKw("try");
        expectOp(":");
        List<PythonNode> body = parseSuite();
        List<PythonNode.ExceptClause> excepts = new ArrayList<>();
        while (matchKw("except")) {
            List<PythonNode> types = List.of();
            String name = null;
            if (!atOp(":")) {
                if (matchOp("(")) {           // except (A, B) as e — parenthesized type tuple
                    List<PythonNode> ts = new ArrayList<>();
                    if (atOp(")")) ts.add(new PythonNode.TupleLit(List.of()));
                    else ts.add(parseTest());
                    while (matchOp(",")) {
                        if (atOp(")")) break;
                        ts.add(parseTest());
                    }
                    expectOp(")");
                    types = ts;
                } else {
                    var names = new ArrayList<PythonNode>();
                    do { names.add(parseTest()); } while (matchOp(","));
                    if (names.size() > 1 && peek().isKw("as")) throw error("exception alias requires parentheses");
                    types = names;
                }
                if (matchKw("as")) name = expectName();
            }
            expectOp(":");
            excepts.add(new PythonNode.ExceptClause(types, name, parseSuite()));
            if (types.isEmpty() && peek().isKw("except")) {
                throw error("bare 'except' must be the last except clause");
            }
        }
        if (excepts.isEmpty() && !peek().isKw("finally")) throw error("expected except or finally after try");
        List<PythonNode> elseBody = List.of();
        if (matchKw("else")) { expectOp(":"); elseBody = parseSuite(); }
        List<PythonNode> finallyBody = List.of();
        if (matchKw("finally")) { expectOp(":"); finallyBody = parseSuite(); }
        return new PythonNode.Try(body, excepts, elseBody, finallyBody);
    }

    /// A suite is either an INDENT…DEDENT block (header ended by NEWLINE) or an inline simple statement.
    private List<PythonNode> parseSuite() {
        if (match(PythonToken.Type.NEWLINE)) {
            expect(PythonToken.Type.INDENT, "INDENT");
            List<PythonNode> body = parseStatements();
            expect(PythonToken.Type.DEDENT, "DEDENT");
            return body;
        }
        return parseSimpleList();
    }

    /// One or more simple statements separated by `;`, terminated by NEWLINE.
    private List<PythonNode> parseSimpleList() {
        List<PythonNode> out = new ArrayList<>();
        do {
            PythonToken start = peek();
            out.add(mark(parseSimple(), start));
        } while (matchOp(";") && !atNewlineOrEnd());
        if (!at(PythonToken.Type.EOF)) expect(PythonToken.Type.NEWLINE, "NEWLINE");
        return out;
    }

    private List<String> parseTypeParameters() {
        if (!matchOp("[")) return List.of();
        var names = new ArrayList<String>();
        boolean defaults = false;
        do {
            String name = expectName();
            if (names.contains(name)) throw error("duplicate type parameter '" + name + "'");
            names.add(name);
            if (matchOp(":")) annotation();
            if (matchOp("=")) {
                defaults = true;
                annotation();
            } else if (defaults) throw error("required type parameter follows default");
        } while (matchOp(",") && !atOp("]"));
        expectOp("]");
        return names;
    }

    private PythonNode parseSimple() {
        if (peek().isKw("type") && tokens.get(pos + 1).is(PythonToken.Type.NAME)) {
            advance();
            String name = expectName();
            var types = parseTypeParameters();
            expectOp("=");
            return new PythonNode.TypeAlias(name, types, annotation());
        }
        if (peek().isKw("global") || peek().isKw("nonlocal")) {
            boolean global = advance().isKw("global");
            var names = new ArrayList<String>();
            do { names.add(expectName()); } while (matchOp(","));
            return new PythonNode.ScopeDirective(global, names);
        }
        if (peek().isKw("import")) { advance(); return parseImport(); }
        if (peek().isKw("from")) { advance(); return parseImportFrom(); }
        if (peek().isKw("return")) {
            if (fnGen.isEmpty()) throw error("'return' requires an enclosing function");
            advance();
            if (atNewlineOrEnd() || atOp(";")) return new PythonNode.Return(null);
            return new PythonNode.Return(parseTestList());
        }
        if (peek().isKw("break")) { advance(); return new PythonNode.Break(); }
        if (peek().isKw("continue")) { advance(); return new PythonNode.Continue(); }
        if (peek().isKw("pass")) { advance(); return new PythonNode.Pass(); }
        if (peek().isKw("raise")) {
            advance();
            if (atNewlineOrEnd() || atOp(";")) return new PythonNode.Raise(null, null);   // bare raise
            PythonNode exc = parseTestList();
            PythonNode from = matchKw("from") ? parseTestList() : null;   // 'from' clause parsed but ignored at emit
            return new PythonNode.Raise(exc, from);
        }
        if (peek().isKw("yield")) {
            markGenerator();
            advance();
            if (atNewlineOrEnd() || atOp(";")) return new PythonNode.Yield(null, false);   // bare yield
            if (matchKw("from")) return new PythonNode.Yield(parseTestList(), true);       // yield from iter
            return new PythonNode.Yield(parseTestList(), false);
        }
        if (peek().isKw("assert")) {
            advance();
            PythonNode cond = parseTest();   // single test (not testlist) so the ',' separates the message
            PythonNode msg = matchOp(",") ? parseTest() : null;
            return new PythonNode.Assert(cond, msg);
        }
        if (peek().isKw("del")) {
            advance();
            List<PythonNode> targets = new ArrayList<>();
            targets.add(parseUnary());
            while (matchOp(",")) {
                if (atNewlineOrEnd() || atOp(";")) break;
                targets.add(parseUnary());
            }
            return new PythonNode.Del(targets);
        }
        // Assignment annotations also describe instance fields such as self.label: str.
        PythonNode first = parseTestList();
        if (matchOp(":")) {
            if (!(first instanceof PythonNode.Name || first instanceof PythonNode.Attribute || first instanceof PythonNode.Index)) {
                throw error("expected a single annotation target");
            }
            PythonNode annotation = annotation();
            if (matchOp("=")) return new PythonNode.Assign(List.of(first), parseTestList(), annotation);
            return new PythonNode.Assign(List.of(first), null, annotation);
        }
        if (atAugOp()) {
            String op = advance().text();
            PythonNode value = parseTestList();
            return new PythonNode.AugAssign(first, op, value);
        }
        if (matchOp("=")) {
            List<PythonNode> targets = new ArrayList<>();
            targets.add(first);
            PythonNode value = parseTestList();
            while (matchOp("=")) {
                targets.add(value);
                value = parseTestList();
            }
            return new PythonNode.Assign(targets, value, null);
        }
        return new PythonNode.ExprStmt(first);
    }

    // ---- expressions ----

    PythonNode parseInterpolation() {
        PythonNode value = parseTestList();
        if (atOp("=")) throw error("debug f-string fields are not supported");
        match(PythonToken.Type.NEWLINE);
        expect(PythonToken.Type.EOF, "end of f-string expression");
        return value;
    }

    PythonNode parseForwardAnnotation() {
        PythonNode value = annotation();
        skipNewlines();
        expect(PythonToken.Type.EOF, "end of annotation");
        return value;
    }

    /// Parses a lambda, disjunction or conditional expression.
    private PythonNode parseNamedExpression() {
        if (!at(PythonToken.Type.NAME) || !tokens.get(pos + 1).isOp(":=")) return parseTest();
        var start = peek();
        String name = expectName();
        advance();
        return mark(new PythonNode.Walrus(name, parseTest()), start);
    }

    private PythonNode parseTest() {
        enter();
        try {
            PythonToken start = peek();
            if (start.isKw("lambda")) return mark(parseLambda(), start);
            PythonNode e = parseOr();
            if (matchKw("if")) {
                PythonNode cond = parseOr();
                expectKw("else");
                PythonNode elseE = parseTest();
                return mark(new PythonNode.Ternary(cond, e, elseE), start);
            }
            return e;
        } finally { depth--; }
    }

    private PythonNode parseLambda() {
        expectKw("lambda");
        List<Param> params = parseParams(":");
        expectOp(":");
        fnGen.push(new boolean[]{false});
        PythonNode body = parseTest();
        return new PythonNode.Lambda(params, body, fnGen.pop()[0]);
    }

    private PythonNode parseOr() {
        PythonToken start = peek();
        PythonNode left = parseAnd();
        while (peek().isKw("or")) {
            var op = advance();
            left = mark(new PythonNode.Binary("or", left, parseAnd()), start, op);
        }
        return left;
    }

    private PythonNode parseAnd() {
        PythonToken start = peek();
        PythonNode left = parseNot();
        while (peek().isKw("and")) {
            var op = advance();
            left = mark(new PythonNode.Binary("and", left, parseNot()), start, op);
        }
        return left;
    }

    private PythonNode parseNot() {
        enter();
        try {
            PythonToken start = peek();
            if (matchKw("not")) return mark(new PythonNode.Unary("not", parseNot()), start);
            return parseComparison();
        } finally { depth--; }
    }

    private PythonNode parseComparison() {
        PythonToken start = peek();
        PythonNode left = parseMath(1);
        PythonToken anchor = peek();
        String op = comparisonOp();
        if (op == null) return left;
        List<PythonNode.Comparison> steps = new ArrayList<>();
        PythonToken current = anchor;
        do {
            steps.add(mark(new PythonNode.Comparison(op, parseMath(1)), current));
            current = peek();
            op = comparisonOp();
        } while (op != null);
        return mark(new PythonNode.Compare(left, steps), start, anchor);
    }

    private PythonNode parseMath(int minPrecedence) {
        PythonToken start = peek();
        PythonNode left = parseUnary();
        while (at(PythonToken.Type.OP)) {
            int precedence = switch (peek().text()) {
                case "|" -> 1;
                case "^" -> 2;
                case "&" -> 3;
                case "<<", ">>" -> 4;
                case "+", "-" -> 5;
                case "*", "/", "//", "%", "@" -> 6;
                default -> 0;
            };
            if (precedence < minPrecedence) break;
            var op = advance();
            left = mark(new PythonNode.Binary(op.text(), left, parseMath(precedence + 1)), start, op);
        }
        return left;
    }

    private PythonNode parseUnary() {
        enter();
        try {
            PythonToken start = peek();
            if (atOp("+") || atOp("-") || atOp("~")) {
                String op = advance().text();
                return mark(new PythonNode.Unary(op, parseUnary()), start);
            }
            // Exponentiation associates right and permits a unary expression on the right.
            boolean await = matchKw("await");
            if (await && !async) throw error("await requires an async function");
            PythonNode value = parsePostfix();
            if (await) value = mark(new PythonNode.Unary("await", value), start);
            if (!atOp("**")) return value;
            var op = advance();
            return mark(new PythonNode.Binary("**", value, parseUnary()), start, op);
        } finally { depth--; }
    }

    private PythonNode parsePostfix() {
        PythonToken start = peek();
        PythonNode atom = parseAtom();
        PythonNode value = origins.get(atom) == null ? mark(atom, start) : atom;
        PythonToken callee = start;
        while (true) {
            if (matchOp("(")) {
                List<PythonNode> args = parseArgList(")");
                expectOp(")");
                value = mark(new PythonNode.Call(value, args), start, callee);
            } else if (atOp("[")) {
                PythonToken bracket = advance();
                PythonNode idx = parseSubscript();
                expectOp("]");
                value = mark(new PythonNode.Index(value, idx), start, bracket);
            } else if (matchOp(".")) {
                callee = peek();
                value = mark(new PythonNode.Attribute(value, expectName()), start, callee);
            } else break;
        }
        return value;
    }

    private PythonNode parseAtom() {
        if (matchOp(".")) {
            expectOp(".");
            expectOp(".");
            return new PythonNode.Name("Ellipsis");
        }
        // yield-expression (yield is an atom in Python, only meaningful inside a generator function).
        if (peek().type() == PythonToken.Type.NAME && "yield".equals(peek().text())) {
            markGenerator();
            advance();
            if (matchKw("from")) return new PythonNode.Yield(parseTest(), true);
            if (atNewlineOrEnd() || atOp(")") || atOp("]") || atOp("}") || atOp(",") || atOp(":") || atOp("=")) {
                return new PythonNode.Yield(null, false);
            }
            return new PythonNode.Yield(parseTestList(), false);
        }
        PythonToken t = peek();
        switch (t.type()) {
            case INT -> { advance(); return new PythonNode.IntLit(new java.math.BigInteger(t.text())); }
            case FLOAT -> { advance(); return new PythonNode.FloatLit(parseFloatLiteral(t)); }
            case STRING, FSTRING -> {
                var parts = new ArrayList<PythonNode>();
                boolean formatted = false;
                do {
                    var part = advance();
                    if (part.is(PythonToken.Type.FSTRING)) {
                        formatted = true;
                        parts.addAll(new FStringParser(part.text(), part.content(), origins, this).parse().parts());
                    } else parts.add(new PythonNode.StrLit(part.text()));
                } while (at(PythonToken.Type.STRING) || at(PythonToken.Type.FSTRING));
                if (formatted) return new PythonNode.FString(parts);
                var text = new StringBuilder();
                for (var part : parts) text.append(((PythonNode.StrLit) part).value());
                return new PythonNode.StrLit(text.toString());
            }
            case NAME -> {
                if (KEYWORDS.contains(t.text()) && !t.isKw("True") && !t.isKw("False") && !t.isKw("None")) {
                    throw error("unexpected keyword '" + t.text() + "'");
                }
                advance();
                return switch (t.text()) {
                    case "True" -> new PythonNode.BoolLit(true);
                    case "False" -> new PythonNode.BoolLit(false);
                    case "None" -> new PythonNode.NoneLit();
                    default -> new PythonNode.Name(t.text());
                };
            }
            case OP -> {
                return parseBracketAtom();
            }
            default -> throw error("unexpected token " + t.type() + " '" + t.text() + "' in expression");
        }
    }

    private PythonNode parseBracketAtom() {
        if (matchOp("(")) {
            if (matchOp(")")) return new PythonNode.TupleLit(List.of()); // ()
            PythonNode first = parseElement();
            if (peek().isKw("for")) {
                // generator expression: (expr for ...)
                List<PythonNode.CompClause> clauses = parseCompClauses();
                expectOp(")");
                return new PythonNode.GenExp(first, clauses);
            }
            if (matchOp(",")) {
                List<PythonNode> elems = new ArrayList<>();
                elems.add(first);
                while (!atOp(")")) {
                    elems.add(parseElement());
                    if (!matchOp(",")) break;
                }
                expectOp(")");
                return new PythonNode.TupleLit(elems);
            }
            if (first instanceof PythonNode.Starred) throw error("starred expression requires a sequence");
            expectOp(")");
            return first; // parenthesized
        }
        if (matchOp("[")) {
            if (matchOp("]")) return new PythonNode.ListLit(List.of()); // []
            PythonNode first = parseElement();
            if (peek().isKw("for")) {
                return parseListCompRest(first);
            }
            List<PythonNode> elems = new ArrayList<>();
            elems.add(first);
            while (matchOp(",")) {
                if (atOp("]")) break;
                elems.add(parseElement());
            }
            expectOp("]");
            return new PythonNode.ListLit(elems);
        }
        if (matchOp("{")) {
            if (matchOp("}")) return new PythonNode.DictLit(List.of(), List.of()); // {}
            if (atOp("**")) {   // dict with a leading **spread
                List<PythonNode> keys = new ArrayList<>();
                List<PythonNode> values = new ArrayList<>();
                advance();
                keys.add(new PythonNode.Starred(parseTest(), true));
                values.add(new PythonNode.NoneLit());
                if (peek().isKw("for")) {
                    var clauses = parseCompClauses();
                    expectOp("}");
                    return new PythonNode.DictComp(keys.getFirst(), values.getFirst(), clauses);
                }
                while (matchOp(",")) {
                    if (atOp("}")) break;
                    if (matchOp("**")) { keys.add(new PythonNode.Starred(parseTest(), true)); values.add(new PythonNode.NoneLit()); }
                    else { PythonNode k = parseTest(); expectOp(":"); keys.add(k); values.add(parseTest()); }
                }
                expectOp("}");
                return new PythonNode.DictLit(keys, values);
            }
            PythonNode first = parseElement();   // *x (set spread) or a plain test
            if (matchOp(":")) {
                PythonNode val = parseTest();
                if (peek().isKw("for")) {
                    List<PythonNode.CompClause> c = parseCompClauses();
                    expectOp("}");
                    return new PythonNode.DictComp(first, val, c);
                }
                List<PythonNode> keys = new ArrayList<>(List.of(first));
                List<PythonNode> values = new ArrayList<>(List.of(val));
                while (matchOp(",")) {
                    if (atOp("}")) break;
                    if (matchOp("**")) { keys.add(new PythonNode.Starred(parseTest(), true)); values.add(new PythonNode.NoneLit()); }
                    else { keys.add(parseTest()); expectOp(":"); values.add(parseTest()); }
                }
                expectOp("}");
                return new PythonNode.DictLit(keys, values);
            }
            if (peek().isKw("for")) {
                List<PythonNode.CompClause> c = parseCompClauses();
                expectOp("}");
                return new PythonNode.SetComp(first, c);
            }
            List<PythonNode> elems = new ArrayList<>(List.of(first));
            while (matchOp(",")) {
                if (atOp("}")) break;
                elems.add(parseElement());
            }
            expectOp("}");
            return new PythonNode.SetLit(elems);
        }
        throw error("unexpected token '" + peek().text() + "' in expression");
    }

    /// A list/tuple/set element: a `*spread` or a plain test.
    private PythonNode parseElement() {
        if (!atOp("*")) return parseNamedExpression();
        return parseTestListElement();
    }

    private PythonNode parseTestListElement() {
        if (matchOp("*")) return new PythonNode.Starred(parseTest(), false);
        return parseTest();
    }

    private PythonNode parseListCompRest(PythonNode element) {
        List<PythonNode.CompClause> clauses = parseCompClauses();
        expectOp("]");
        return new PythonNode.ListComp(element, clauses);
    }

    /// One or more `for target in iter [if cond]*` clauses (Python allows nested for / multiple if).
    private List<PythonNode.CompClause> parseCompClauses() {
        List<PythonNode.CompClause> clauses = new ArrayList<>();
        while (matchKw("for")) {
            PythonNode target = parseTargetList();
            expectKw("in");
            PythonNode iter = parseOr();
            clauses.add(new PythonNode.ForComp(target, iter));
            while (matchKw("if")) clauses.add(new PythonNode.IfComp(parseOr()));
        }
        return clauses;
    }

    private PythonNode annotation() { return parseTest(); }

    /// Parses a subscript: a plain index expr, or a slice `[lo:up:step]` (any part optional).
    private PythonNode parseSubscript() {
        if (atOp(":")) return parseSliceRest(null);     // [:stop...]
        PythonNode first = parseTestList();
        if (atOp(":")) return parseSliceRest(first);    // [lo:...]
        return first;                                    // plain index
    }

    private PythonNode parseSliceRest(PythonNode lower) {
        expectOp(":");
        PythonNode upper = null;
        if (!atOp("]") && !atOp(":")) upper = parseTest();
        PythonNode step = null;
        if (matchOp(":") && !atOp("]")) step = parseTest();
        return new PythonNode.Slice(lower, upper, step);
    }

    private PythonNode targetElement() {
        return matchOp("*") ? new PythonNode.Starred(parseUnary(), false) : parseUnary();
    }

    /// Loop targets stop before the `in` operator.
    private PythonNode parseTargetList() {
        PythonNode first = targetElement();
        if (matchOp(",")) {
            List<PythonNode> elems = new ArrayList<>();
            elems.add(first);
            while (!atOp(")") && !peek().isKw("in") && !atOp("=") && !atOp(":")) {
                elems.add(targetElement());
                if (!matchOp(",")) break;
            }
            return new PythonNode.TupleLit(elems);
        }
        if (first instanceof PythonNode.Starred) throw error("starred target requires a sequence");
        return first;
    }

    /// testlist: one expression, or a tuple if a comma follows.
    private PythonNode parseTestList() {
        PythonNode first = parseTestListElement();
        if (atOp(",")) {
            List<PythonNode> elems = new ArrayList<>();
            elems.add(first);
            while (matchOp(",")) {
                if (atNewlineOrEnd() || atOp(";") || atOp(")") || atOp("]") || atOp("}") || atOp("=") || atOp(":")
                        || at(PythonToken.Type.DEDENT)) break;
                elems.add(parseTestListElement());
            }
            return new PythonNode.TupleLit(elems);
        }
        if (first instanceof PythonNode.Starred) throw error("starred expression requires a sequence");
        return first;
    }

    private List<PythonNode> parseArgList(String close) {
        List<PythonNode> args = new ArrayList<>();
        if (atOp(close)) return args;
        var keys = new java.util.HashSet<String>();
        boolean keywords = false;
        boolean spread = false;
        boolean first = true;
        while (true) {
            if (matchOp("**")) {
                keywords = spread = true;
                args.add(new PythonNode.Starred(parseTest(), true));
            } else if (atOp("*")) {
                if (spread) throw error("iterable unpacking cannot follow keyword unpacking");
                advance();
                args.add(new PythonNode.Starred(parseTest(), false));
            }
            else if (peek().type() == PythonToken.Type.NAME && pos + 1 < tokens.size()
                    && tokens.get(pos + 1).isOp("=")) {
                keywords = true;
                if (!keys.add(peek().text())) throw error("duplicate keyword argument '" + peek().text() + "'");
                String name = expectName();
                advance(); // '='
                args.add(new PythonNode.Kwarg(name, parseTest()));
            } else {
                if (keywords) throw error("positional argument follows keyword argument");
                PythonNode e = parseNamedExpression();
                if (first && peek().isKw("for")) {
                    // sole generator-expression argument: f(x for x in xs)
                    args.add(new PythonNode.GenExp(e, parseCompClauses()));
                    return args;
                }
                args.add(e);
            }
            first = false;
            if (!matchOp(",")) break;
            if (atOp(close)) break;   // trailing comma
        }
        return args;
    }

    private PythonNode parseImport() {
        List<PythonNode.Spec> specs = new ArrayList<>();
        while (true) {
            PythonToken start = peek();
            String mod = parseDottedName();
            specs.add(importSpec(mod, start));
            if (!matchOp(",")) break;
        }
        return new PythonNode.Import(specs);
    }

    private PythonNode parseImportFrom() {
        StringBuilder prefix = new StringBuilder();
        while (matchOp(".")) prefix.append('.');
        String module = prefix + (!prefix.isEmpty() && peek().isKw("import") ? "" : parseDottedName());
        expectKw("import");
        if (matchOp("*")) return new PythonNode.ImportFrom(module, List.of(), true);
        boolean grouped = matchOp("(");
        List<PythonNode.Spec> specs = new ArrayList<>();
        while (true) {
            PythonToken start = peek();
            specs.add(importSpec(expectName(), start));
            if (!matchOp(",") || (grouped && atOp(")"))) break;
        }
        if (grouped) expectOp(")");
        return new PythonNode.ImportFrom(module, specs, false);
    }

    private PythonNode.Spec importSpec(String name, PythonToken start) {
        if (!matchKw("as")) return mark(new PythonNode.Spec(name, null), start);
        PythonToken alias = peek();
        return mark(new PythonNode.Spec(name, expectName()), start, alias);
    }

    private String parseDottedName() {
        StringBuilder sb = new StringBuilder(expectName());
        while (matchOp(".")) sb.append('.').append(expectName());
        return sb.toString();
    }

    private List<Param> parseParams(String terminator) {
        List<Param> params = new ArrayList<>();
        var names = new java.util.HashSet<String>();
        boolean defaults = false, slash = false, keywords = false, bareStar = false, keywordDict = false;
        while (!atOp(terminator)) {
            if (keywordDict) throw error("no parameters may follow **kwargs");
            if (matchOp("/")) {
                if (slash || keywords || params.isEmpty()) throw error("invalid positional-only separator");
                slash = true;
                params.replaceAll(Param::positional);
            } else if (atOp("*") && tokens.get(pos + 1).isOp(",")) {
                if (keywords) throw error("duplicate keyword-only separator");
                advance();
                bareStar = keywords = true;
            } else {
                boolean star = matchOp("*"), kwDict = !star && matchOp("**");
                if (star && keywords) throw error("multiple variadic parameters");
                if (!names.add(peek().text())) throw error("duplicate parameter '" + peek().text() + "'");
                String name = expectName();
                PythonNode annotation = terminator.equals(")") && matchOp(":") ? annotation() : null;
                PythonNode def = null;
                if (matchOp("=")) {
                    if (star || kwDict) throw error("variadic parameters cannot have defaults");
                    defaults = true;
                    def = parseTest();
                } else if (defaults && !keywords && !star && !kwDict) throw error("required parameter follows default parameter");
                var kind = star ? PythonNode.ParameterKind.VARARGS : kwDict ? PythonNode.ParameterKind.KEYWORDS
                        : keywords ? PythonNode.ParameterKind.KEYWORD : PythonNode.ParameterKind.ORDINARY;
                params.add(new Param(name, def, kind, annotation));
                keywords |= star;
                keywordDict = kwDict;
                if (!kwDict) bareStar = false;
            }
            if (!matchOp(",")) break;
        }
        if (bareStar) throw error("keyword-only separator requires a named argument");
        return params;
    }

    // ---- token helpers ----

    /// Marks the innermost function as a generator (called whenever a `yield` is parsed).
    private void markGenerator() {
        if (fnGen.isEmpty()) throw error("'yield' requires an enclosing function");
        fnGen.peek()[0] = true;
    }

    private PythonToken peek() { return tokens.get(pos); }
    private PythonToken advance() { return tokens.get(pos++); }
    private boolean at(PythonToken.Type t) { return peek().type() == t; }
    private boolean atOp(String op) { return peek().isOp(op); }
    private boolean match(PythonToken.Type t) { if (at(t)) { advance(); return true; } return false; }
    private boolean matchOp(String op) { if (atOp(op)) { advance(); return true; } return false; }
    private boolean matchKw(String kw) { if (peek().isKw(kw)) { advance(); return true; } return false; }
    private void expect(PythonToken.Type t, String what) {
        if (!match(t)) throw error("expected " + what + " but found " + peek().type() + " '" + peek().text() + "'");
    }
    private void expectOp(String op) { if (!matchOp(op)) throw error("expected '" + op + "' but found '" + peek().text() + "'"); }
    private void expectKw(String kw) { if (!matchKw(kw)) throw error("expected '" + kw + "' but found '" + peek().text() + "'"); }
    private String expectName() {
        if (peek().type() != PythonToken.Type.NAME || KEYWORDS.contains(peek().text())) throw error("expected name but found '" + peek().text() + "'");
        return advance().text();
    }

    private boolean atNewlineOrEnd() {
        return at(PythonToken.Type.NEWLINE) || at(PythonToken.Type.EOF);
    }
    private boolean atAugOp() {
        if (peek().type() != PythonToken.Type.OP) return false;
        String t = peek().text();
        return t.equals("+=") || t.equals("-=") || t.equals("*=") || t.equals("/=") || t.equals("//=")
                || t.equals("%=") || t.equals("**=") || t.equals("@=") || t.equals("&=") || t.equals("|=")
                || t.equals("^=") || t.equals("<<=") || t.equals(">>=");
    }
    private boolean isCompoundKw() {
        PythonToken p = peek();
        if (p.isKw("def") || p.isKw("class") || p.isKw("if") || p.isKw("for")
                || p.isKw("async") || p.isKw("while") || p.isKw("try") || p.isKw("with")) return true;
        // 'match' is a SOFT keyword: it is a match-statement only when the rest of the logical line
        // has the form '<subject> :' (a ':' at bracket-depth 0 before the NEWLINE), so that 'match'
        // used as an ordinary identifier ('match = 5', a bare 'match', 'match(x)' call) still works.
        return p.isKw("match") && looksLikeMatchHeader();
    }

    private boolean looksLikeMatchHeader() {
        int depth = 0;
        for (int i = pos + 1; i < tokens.size(); i++) {
            PythonToken tk = tokens.get(i);
            if (tk.type() == PythonToken.Type.NEWLINE || tk.type() == PythonToken.Type.EOF) return false;
            if (tk.type() == PythonToken.Type.OP) {
                switch (tk.text()) {
                    case "(", "[", "{" -> depth++;
                    case ")", "]", "}" -> depth--;
                    case ":" -> {
                        if (depth == 0 && i > pos + 1 && tokens.get(i + 1).is(PythonToken.Type.NEWLINE)) return true;
                    }
                    case ";", "=" -> { if (depth == 0) return false; }
                    default -> { }
                }
            }
        }
        return false;
    }
    private void skipNewlines() { while (at(PythonToken.Type.NEWLINE)) advance(); }

    /// Returns the comparison operator at the cursor (handling `not in`/`is not`), or null.
    private String comparisonOp() {
        if (peek().isKw("in")) { advance(); return "in"; }
        if (peek().isKw("not") && pos + 1 < tokens.size() && tokens.get(pos + 1).isKw("in")) {
            advance(); advance(); return "not in";
        }
        if (peek().isKw("is")) {
            advance();
            if (matchKw("not")) return "is not";
            return "is";
        }
        if (peek().type() == PythonToken.Type.OP) {
            String t = peek().text();
            switch (t) {
                case "==", "!=", "<", ">", "<=", ">=" -> { advance(); return t; }
                default -> { return null; }
            }
        }
        return null;
    }

    /// Reports the offending token's original Python line and column.
    private IllegalArgumentException error(String msg) {
        PythonToken t = peek();
        return new NekoCompileException("python parse error at line " + t.line() + ", col " + t.col() + ": " + msg,
                t.line(), t.col());
    }
}
