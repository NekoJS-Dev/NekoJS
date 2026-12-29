package com.tkisor.nekojs.core.compiler;

import java.util.*;

/** Minimal JavaScript AST parser used by preflight validators to inspect calls and member accesses. */
public final class ValParser {
    private final String src;
    private final int n;
    private int pos;

    private ValParser(String source) { this(source, 0, source.length()); }

    private ValParser(String source, int start, int end) {
        this.src = source;
        this.n = end;
        this.pos = start;
    }

    public static ValNode.Block parse(String source) {
        return new ValParser(source).parseProgram();
    }

    // ---- entry ----

    private ValNode.Block parseProgram() {
        List<ValNode> stmts = new ArrayList<>();
        ValNode.Block root = new ValNode.Block(stmts, null, new LinkedHashMap<>(), 0, n);
        while (pos < n) {
            skipWsCmt();
            if (pos >= n) break;
            int before = pos;
            ValNode s = parseStatement(root);
            if (s != null) stmts.add(s);
            if (pos == before) {
                // A failed parse can restore the cursor. Skip one character to guarantee progress.
                pos++;
            }
        }
        return root;
    }

    private ValNode parseStatement(ValNode.Block block) {
        skipWsCmt();
        if (pos >= n) return null;
        int start = pos;
        if (matchKw("const")) return parseVarDecl(ValNode.DeclarationKind.CONST, start, block);
        if (matchKw("let")) return parseVarDecl(ValNode.DeclarationKind.LET, start, block);
        if (matchKw("var")) return parseVarDecl(ValNode.DeclarationKind.VAR, start, block);
        if (matchKw("function")) return parseFuncDecl(start);
        if (matchKw("import")) {
            if (imports(block)) return null;
            pos = start;
        }
        if (matchKw("class")) {
            skipWsCmt();
            String name = readIdent();
            if (name != null) declare(block, ValNode.DeclarationKind.LET, name, null, start);
            skipWsCmt();
            if (matchKw("extends")) {
                ValNode base = parseExpr();
                if (base != null) block.stmts().add(base);
            }
            skipWsCmt();
            return parseBlock(true);
        }
        if (matchKw("catch")) {
            skipWsCmt();
            List<String> params = tryArrowParams();
            skipWsCmt();
            ValNode.Block body = parseBlock();
            if (body != null) {
                if (params != null) for (var name : params) declare(body, ValNode.DeclarationKind.LET, name, null, start);
                return body;
            }
            pos = start;
        }
        if (matchKw("for")) {
            skipWsCmt();
            if (matchKw("await")) skipWsCmt();
            if (peek() == '(') {
                int begin = ++pos;
                while (pos < n && peek() != ')') {
                    int end = scanInitializer(pos, false, false);
                    pos = end;
                    if (peek() == ';') pos++;
                    else break;
                }
                var loop = new ValParser(src, begin, pos).parseProgram();
                if (peek() == ')') pos++;
                ValNode body = parseStatement(loop);
                if (body != null) loop.stmts().add(body);
                return new ValNode.Block(loop.stmts(), null, loop.scope(), start, pos);
            }
            pos = start;
        }
        ValNode e = parseExpr();
        skipSemi();
        return e;
    }

    // ---- declarations ----

    private boolean imports(ValNode.Block block) {
        int start = pos;
        skipWsCmt();
        if (peek() == '.' || peek() == '(') return false;
        Map<String, String> names = new LinkedHashMap<>();
        if (isIdStart(peek())) {
            names.put(readIdent(), "default");
            skipWsCmt();
            if (match(",")) skipWsCmt();
        }
        if (match("*")) {
            skipWsCmt();
            if (!matchKw("as")) return false;
            skipWsCmt();
            if (!isIdStart(peek())) return false;
            names.put(readIdent(), "*");
        } else if (match("{")) {
            skipWsCmt();
            while (pos < n && !match("}")) {
                String key = peek() == '\'' || peek() == '"' ? parseStringLiteral().value() : readIdent();
                if (key == null) return false;
                String local = key;
                skipWsCmt();
                if (matchKw("as")) {
                    skipWsCmt();
                    local = readIdent();
                    if (local == null) return false;
                }
                names.put(local, key);
                skipWsCmt();
                match(",");
                skipWsCmt();
            }
        }
        skipWsCmt();
        if (matchKw("from")) skipWsCmt();
        if (peek() != '\'' && peek() != '"') return false;
        String module = parseStringLiteral().value();
        names.forEach((local, key) -> block.stmts().add(new ValNode.ImportBinding(local, key, module, start, pos)));
        return true;
    }

    private void declare(ValNode.Block block, ValNode.DeclarationKind kind, String name, ValNode init, int start) {
        var decl = new ValNode.VarDecl(kind, name, init, start, pos);
        block.stmts().add(decl);
        block.scope().put(name, decl);
    }

    private void pattern(ValNode.Block block, ValNode.DeclarationKind kind) {
        boolean object = peek() == '{';
        char close = object ? '}' : ']';
        pos++;
        while (pos < n) {
            skipWsCmt();
            if (peek() == close) { pos++; return; }
            if (match(",")) continue;
            if (match("...")) skipWsCmt();
            int begin = pos;
            if (peek() == '[' || peek() == '{') pattern(block, kind);
            else {
                String name = readIdent();
                if (name == null) { pos++; continue; }
                skipWsCmt();
                if (object && match(":")) {
                    skipWsCmt();
                    begin = pos;
                    if (peek() == '[' || peek() == '{') { pattern(block, kind); continue; }
                    name = readIdent();
                }
                if (name != null) declare(block, kind, name, null, begin);
            }
            skipWsCmt();
            if (match("=")) {
                int end = scanInitializer(pos, true, false);
                var fallback = new ValParser(src, pos, end).parseInitializer();
                if (fallback != null) block.stmts().add(fallback);
                pos = end;
            }
        }
    }

    private ValNode.VarDecl parseVarDecl(ValNode.DeclarationKind kind, int start, ValNode.Block block) {
        int declarationStart = start;
        while (pos < n) {
            skipWsCmt();
            String name;
            if (peek() == '[' || peek() == '{') {
                pattern(block, kind);
                name = null;
            } else if (isIdStart(peek())) name = readIdent();
            else break;
            skipWsCmt();
            ValNode init = null;
            if (peek() == '=') {
                pos++;
                skipWsCmt();
                int initializerStart = pos;
                int initializerEnd = scanInitializer(initializerStart, true, true);
                init = new ValParser(src, initializerStart, initializerEnd).parseInitializer();
                pos = initializerEnd;
            }
            int declarationEnd = pos;
            skipWsCmt();
            boolean another = peek() == ',';
            if (another || peek() == ';') pos++;
            ValNode.VarDecl decl = new ValNode.VarDecl(kind, name, init, declarationStart,
                    another ? declarationEnd : pos);
            if (name != null) {
                block.stmts().add(decl);
                block.scope().put(name, decl);
            } else if (init != null) block.stmts().add(init);
            if (!another) return null;
            skipWsCmt();
            declarationStart = pos;
        }
        if (pos == start) pos++;
        return null;
    }

    private ValNode parseInitializer() {
        int start = pos;
        ValNode first = parseExpr();
        skipWsCmt();
        if (first != null && pos == n) return first;
        List<ValNode> expressions = new ArrayList<>();
        if (first != null) expressions.add(first);
        ValNode.Block fragments = new ValNode.Block(expressions, null, new LinkedHashMap<>(), start, n);
        while (pos < n) {
            skipWsCmt();
            if (pos >= n) break;
            int before = pos;
            ValNode expression = parseStatement(fragments);
            if (expression != null) expressions.add(expression);
            if (pos == before) pos++;
        }
        return fragments;
    }

    private int scanInitializer(int start, boolean stopAtComma, boolean asi) {
        int cursor = start;
        int depth = 0;
        boolean operandExpected = true;
        while (cursor < n) {
            char current = src.charAt(cursor);
            if (current == '\'' || current == '"') {
                cursor = NekoSourceLexerBase.skipString(src, n, cursor, current);
                operandExpected = false;
                continue;
            }
            if (current == '`') {
                cursor = NekoSourceLexerBase.skipTemplate(src, n, cursor);
                operandExpected = false;
                continue;
            }
            if (current == '/' && cursor + 1 < n) {
                char next = src.charAt(cursor + 1);
                if (next == '/') {
                    cursor = NekoSourceLexerBase.skipLineComment(src, n, cursor + 2);
                    continue;
                }
                if (next == '*') {
                    int commentEnd = NekoSourceLexerBase.skipBlockComment(src, n, cursor + 2);
                    if (asi && depth == 0 && !operandExpected
                            && containsLineBreak(cursor, commentEnd) && !continuesInitializer(commentEnd)) return cursor;
                    cursor = commentEnd;
                    continue;
                }
                if (operandExpected) {
                    cursor = NekoSourceLexerBase.skipRegex(src, n, cursor + 1);
                    operandExpected = false;
                    continue;
                }
            }
            if (depth == 0) {
                if (current == ';' || current == '}' || current == ')' || current == ']') return cursor;
                if (stopAtComma && current == ',') return cursor;
                if (asi && NekoSourceLexerBase.isLineTerminator(current)
                        && !operandExpected && !continuesInitializer(cursor)) return cursor;
            }
            if (Character.isWhitespace(current)) { cursor++; continue; }
            if (isIdStart(current)) {
                int tokenEnd = NekoSourceLexerBase.readIdentifierEnd(src, n, cursor);
                String token = src.substring(cursor, tokenEnd);
                operandExpected = expectsOperandAfter(token);
                cursor = tokenEnd;
                continue;
            }
            if (Character.isDigit(current)) {
                cursor++;
                while (cursor < n && (isIdPart(src.charAt(cursor)) || src.charAt(cursor) == '.')) cursor++;
                operandExpected = false;
                continue;
            }
            if (current == '(' || current == '[' || current == '{') {
                depth++;
                operandExpected = true;
            } else if (current == ')' || current == ']' || current == '}') {
                depth--;
                operandExpected = false;
            } else {
                operandExpected = ".".indexOf(current) < 0;
                if ((current == '+' || current == '-') && cursor + 1 < n
                        && src.charAt(cursor + 1) == current) {
                    cursor++;
                    operandExpected = false;
                }
            }
            cursor++;
        }
        return n;
    }

    private static boolean expectsOperandAfter(String token) {
        return switch (token) {
            case "return", "throw", "new", "delete", "void", "typeof",
                    "yield", "await", "in", "instanceof" -> true;
            default -> false;
        };
    }

    private boolean containsLineBreak(int start, int end) {
        for (int cursor = start; cursor < end; cursor++) {
            if (NekoSourceLexerBase.isLineTerminator(src.charAt(cursor))) return true;
        }
        return false;
    }

    private boolean continuesInitializer(int start) {
        int cursor = NekoSourceLexerBase.skipCommentOrWhitespace(src, n, start);
        if (cursor >= n) return false;
        char current = src.charAt(cursor);
        if (current == '!') return cursor + 1 < n && src.charAt(cursor + 1) == '=';
        if ((current == '+' || current == '-') && cursor + 1 < n
                && src.charAt(cursor + 1) == current) return false;
        return ",.([`?+-*/%&|^<>=!".indexOf(current) >= 0;
    }

    private ValNode parseFuncDecl(int start) {
        skipWsCmt();
        if (match("*")) skipWsCmt();
        String name = readIdent();
        skipWsCmt();
        if (peek() != '(') return null;
        pos++;
        var defaults = new ArrayList<ValNode>();
        List<String> params = parseParenParams(defaults);
        if (params == null) {
            int depth = 1;
            while (pos < n && depth > 0) {
                char c = peek();
                if (c == '(' || c == '{' || c == '[') depth++;
                else if (c == ')' || c == '}' || c == ']') depth--;
                pos++;
            }
            params = List.of();
        }
        skipWsCmt();
        ValNode.Block body = parseBlock();
        List<ValNode> stmts = body != null ? body.stmts() : new ArrayList<>();
        stmts.addAll(0, defaults);
        return new ValNode.FuncDecl(name != null ? name : "", params, stmts, start, pos);
    }

    // ---- expressions ----

    private ValNode parseExpr() {
        int saved = pos;
        ValNode lhs = parseMemberChain();
        if (lhs instanceof ValNode.Identifier id && !containsLineBreak(id.end(), pos) && match("=>")) {
            return parseArrowBody(List.of(id.name()), saved);
        }
        if (lhs instanceof ValNode.Identifier id && peek() == '=' && peek(1) != '=' && peek(1) != '>') {
            int start = ++pos;
            int end = scanInitializer(start, true, true);
            ValNode value = new ValParser(src, start, end).parseInitializer();
            pos = end;
            return new ValNode.Assignment(id.name(), value, saved, end);
        }
        if (lhs == null) { pos = saved; return null; }
        return lhs;
    }

    private ValNode parseMemberChain() {
        ValNode obj = parsePrimary();
        if (obj == null) return null;
        return parseSuffix(obj);
    }

    private ValNode parsePrimary() {
        skipWsCmt();
        if (pos >= n) return null;
        char c = peek();
        if (isIdStart(c)) {
            int start = pos;
            if (matchKw("function")) return parseFuncDecl(start);
            String name = readIdent();
            if ("async".equals(name)) {
                // Only commit to the contextual keyword when a function or arrow follows.
                int identifierEnd = pos;
                skipWsCmt();
                if (!containsLineBreak(identifierEnd, pos)) {
                    if (matchKw("function")) return parseFuncDecl(start);
                    List<String> params = isIdStart(peek()) ? List.of(readIdent()) : tryArrowParams();
                    if (params != null && matchArrow()) return parseArrowBody(params, start);
                }
                pos = identifierEnd;
            }
            if (name != null) return new ValNode.Identifier(name, start, pos);
        }
        if (c == '\'' || c == '"') return parseStringLiteral();
        if (c == '`') return parseTemplate();
        if (c == '/' && NekoSourceLexerBase.looksLikeRegexStart(src, n, pos)) {
            int start = pos;
            pos = NekoSourceLexerBase.skipRegex(src, n, pos + 1);
            return new ValNode.Identifier("", start, pos);
        }
        if (Character.isDigit(c) || (c == '.' && Character.isDigit(peek(1)))) return parseNumberLiteral();
        if (c == '[') return parseBracketContents();
        if (c == '{') return parseBlock(startsObjectLiteral());
        if (c == '(') {
            int start = pos;
            List<String> params = tryArrowParams();
            if (params != null && matchArrow()) return parseArrowBody(params, start);
            pos = start + 1;
            skipWs();
            ValNode expr = parseExpr();
            skipWs(); if (peek() == ')') pos++;
            return expr;
        }
        pos++; return null;
    }

    private ValNode.Block parseBracketContents() {
        int start = pos++;
        List<ValNode> elements = new ArrayList<>();
        while (pos < n) {
            skipWsCmt();
            if (pos >= n) break;
            if (peek() == ']') { pos++; break; }
            int before = pos;
            ValNode element = parseExpr();
            if (element != null) elements.add(element);
            skipWsCmt();
            if (peek() == ',') pos++;
            if (pos == before) pos++;
        }
        // Arrays and compound computed keys both keep every expression up to the closing bracket.
        return new ValNode.Block(elements, null, Map.of(), start, pos);
    }

    private ValNode parseSuffix(ValNode obj) {
        while (pos < n) {
            skipWsCmt();
            char c = peek();
            if (c == '.') {
                pos++; skipWsCmt(); int ms = pos; String m = readIdent(); if (m == null) break;
                obj = new ValNode.MemberAccess(obj, m, false, ms, pos);
            } else if (c == '?' && peek(1) == '.') {
                pos += 2; skipWsCmt();
                if (peek() == '[') {
                    obj = parseBracketAccess(obj, true);
                } else {
                    int ms = pos; String m = readIdent(); if (m == null) break;
                    obj = new ValNode.MemberAccess(obj, m, false, ms, pos);
                }
            } else if (c == '[') {
                // A bare keyword such as 'return' introduces an array operand. A property
                // with the same spelling, as in obj.return[key], remains a computed access.
                obj = obj instanceof ValNode.Identifier id && expectsOperandAfter(id.name())
                        ? parseBracketContents() : parseBracketAccess(obj, false);
            } else if (c == '(') {
                pos++; skipWsCmt();
                List<ValNode> args = new ArrayList<>();
                while (pos < n && peek() != ')') {
                    int beforeArg = pos;
                    // A compound argument is still one argument for overload resolution.
                    int end = scanInitializer(pos, true, false);
                    ValNode a = new ValParser(src, pos, end).parseInitializer();
                    if (a != null) args.add(a);
                    pos = end;
                    skipWsCmt(); if (peek() == ',') pos++; skipWsCmt();
                    if (pos == beforeArg) pos++;
                }
                if (peek() == ')') pos++;
                obj = new ValNode.CallExpr(obj, args, pos, pos);
            } else break;
        }
        return obj;
    }

    private ValNode parseBracketAccess(ValNode obj, boolean optional) {
        int start = pos;
        ValNode.Block contents = parseBracketContents();
        ValNode key = contents.stmts().size() == 1 ? contents.stmts().getFirst() : contents;
        if (key instanceof ValNode.StringLiteral literal) {
            return new ValNode.MemberAccess(obj, literal.value(), true, literal.start(), pos);
        }
        return new ValNode.ComputedMemberAccess(obj, key, optional, start, pos);
    }

    private boolean matchArrow() {
        int parameterEnd = pos;
        skipWsCmt();
        return !containsLineBreak(parameterEnd, pos) && match("=>");
    }

    private ValNode.ArrowFunc parseArrowBody(List<String> params, int start) {
        skipWsCmt();
        List<ValNode> body = new ArrayList<>();
        if (peek() == '{') { ValNode.Block b = parseBlock(); body.addAll(b.stmts()); }
        else {
            int expressionStart = pos;
            int expressionEnd = scanInitializer(expressionStart, true, true);
            ValNode expression = new ValParser(src, expressionStart, expressionEnd).parseInitializer();
            if (expression != null) body.add(expression);
            pos = expressionEnd;
        }
        return new ValNode.ArrowFunc(params, body, start, pos);
    }

    private boolean startsObjectLiteral() {
        int previous = NekoSourceLexerBase.previousNonWhitespace(src, n, pos - 1);
        if (previous >= 0 && (src.charAt(previous) == '/' || containsLineBreak(previous + 1, pos))) {
            previous = NekoSourceLexerBase.previousNonTrivia(src, n, previous);
        }
        if (previous < 0) return false;
        if ("=([,:?&|".indexOf(src.charAt(previous)) >= 0) return true;
        int end = previous + 1;
        while (previous >= 0 && isIdPart(src.charAt(previous))) previous--;
        return switch (src.substring(previous + 1, end)) {
            case "return", "yield" -> !containsLineBreak(end, pos);
            case "await", "throw", "default" -> true;
            default -> false;
        };
    }

    private ValNode.ObjectMethod tryObjectMethod() {
        int start = pos;
        if (match("*")) skipWsCmt();
        String key = readMethodKey();
        int keyEnd = pos;
        skipWsCmt();
        if (peek() != '(' && ("get".equals(key) || "set".equals(key)
                || "async".equals(key) && !containsLineBreak(keyEnd, pos))) {
            if ("async".equals(key) && match("*")) skipWsCmt();
            key = readMethodKey();
            skipWsCmt();
        }
        var defaults = new ArrayList<ValNode>();
        List<String> params = key == null || !match("(") ? null : parseParenParams(defaults);
        skipWsCmt();
        if (params == null || peek() != '{') {
            pos = start;
            return null;
        }
        ValNode.Block body = parseBlock();
        body.stmts().addAll(0, defaults);
        return new ValNode.ObjectMethod(key, params, body, start, pos);
    }

    private String readMethodKey() {
        if (peek() == '\'' || peek() == '"') return parseStringLiteral().value();
        return isIdStart(peek()) ? readIdent() : null;
    }

    private ValNode.Block parseBlock() {
        return parseBlock(false);
    }

    private ValNode.Block parseBlock(boolean objectLiteral) {
        if (peek() != '{') return null;
        int start = pos; pos++;
        List<ValNode> stmts = new ArrayList<>();
        ValNode.Block block = new ValNode.Block(stmts, null, new LinkedHashMap<>(), start, 0);
        boolean propertyStart = objectLiteral;
        while (pos < n) {
            skipWsCmt();
            if (pos >= n) break;
            if (peek() == '}') { pos++; break; }
            if (objectLiteral && match(",")) {
                propertyStart = true;
                continue;
            }
            int before = pos;
            // Only property positions admit a method. A call followed by a statement
            // block in a function or control-flow body must keep its call diagnostics.
            ValNode s = propertyStart ? tryObjectMethod() : null;
            propertyStart = s != null;
            if (s == null) s = parseStatement(block);
            if (s != null) stmts.add(s);
            if (pos == before) pos++;
        }
        return new ValNode.Block(stmts, block.parent(), block.scope(), start, pos);
    }

    private List<String> tryArrowParams() {
        int saved = pos;
        if (peek() == '(') {
            pos++;
            List<String> ps = parseParenParams(null);
            if (ps != null) return ps;
        }
        pos = saved; return null;
    }

    private List<String> parseParenParams(List<ValNode> defaults) {
        List<String> params = new ArrayList<>();
        skipWsCmt();
        while (pos < n) {
            if (match(")")) return params;
            if (match("...")) skipWsCmt();
            if (!isIdStart(peek())) return null;
            params.add(readIdent());
            skipWsCmt();
            if (defaults != null && match("=")) {
                int end = scanInitializer(pos, true, false);
                ValNode value = new ValParser(src, pos, end).parseInitializer();
                if (value != null) defaults.add(value);
                pos = end;
                skipWsCmt();
            }
            if (match(",")) { skipWsCmt(); continue; }
            if (match(")")) return params;
            return null;
        }
        return null;
    }

    private ValNode.NumberLiteral parseNumberLiteral() {
        int start = pos;
        while (pos < n) {
            char c = peek();
            if (Character.isDigit(c) || c == '.' || c == 'x' || c == 'X'
                    || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F')
                    || c == 'e' || c == 'E' || c == '+' || c == '-') {
                pos++;
            } else {
                break;
            }
        }
        return new ValNode.NumberLiteral(src.substring(start, pos), start, pos);
    }

    private ValNode.StringLiteral parseStringLiteral() {
        int start = pos;
        pos = NekoSourceLexerBase.skipString(src, n, start, peek());
        String raw = src.substring(start, pos);
        String value = NekoSourceLexerBase.decodeString(raw);
        return new ValNode.StringLiteral(value == null ? raw : value, start, pos);
    }

    private ValNode parseTemplate() {
        int start = pos++;
        var expressions = new ArrayList<ValNode>();
        while (pos < n) {
            char c = src.charAt(pos++);
            if (c == '\\') pos = Math.min(pos + 1, n);
            else if (c == '`') break;
            else if (c == '$' && peek() == '{') {
                int begin = ++pos;
                int end = scanInitializer(begin, false, false);
                var value = new ValParser(src, begin, end).parseInitializer();
                if (value != null) expressions.add(value);
                pos = end;
                if (peek() == '}') pos++;
            }
        }
        return new ValNode.Block(expressions, null, Map.of(), start, pos);
    }

    // ---- lexer utils ----

    private void skipWs() { while (pos < n && Character.isWhitespace(src.charAt(pos))) pos++; }
    private void skipWsCmt() { pos = NekoSourceLexerBase.skipCommentOrWhitespace(src, n, pos); }
    private void skipSemi() { skipWs(); if (pos < n && src.charAt(pos) == ';') pos++; }
    private char peek() { return pos < n ? src.charAt(pos) : '\0'; }
    private char peek(int a) { return pos + a < n ? src.charAt(pos + a) : '\0'; }
    private boolean match(String kw) {
        int end = pos + kw.length(); if (end > n) return false;
        for (int i = 0; i < kw.length(); i++) if (src.charAt(pos + i) != kw.charAt(i)) return false;
        if (isIdPart(kw.charAt(kw.length() - 1)) && end < n && isIdPart(src.charAt(end))) return false;
        pos = end; return true;
    }
    private boolean matchKw(String kw) { int saved = pos; boolean ok = match(kw); if (!ok) pos = saved; return ok; }
    private String readIdent() { int s = pos; while (pos < n && isIdPart(src.charAt(pos))) pos++; return pos > s ? src.substring(s, pos) : null; }
    private static boolean isIdStart(char c) { return NekoSourceLexerBase.isIdentifierStart(c); }
    private static boolean isIdPart(char c) { return NekoSourceLexerBase.isIdentifierPart(c); }
}
