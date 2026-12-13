package com.tkisor.nekojs.core.compiler;

import java.math.BigInteger;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Two-pass TypeScript-to-JavaScript type-erasure compiler that preserves line/column mappings via source maps. */
public final class NekoTypeScriptCompiler {
    private NekoTypeScriptCompiler() {}

    static TypeScriptTransformResult erasePreservingSourceMap(Path file, String source, String sourceMap) {
        String original = source == null ? "" : source;
        return new Eraser(file, original, sourceMap).eraseDetailed();
    }

    static TypeScriptTransformResult eraseDetailed(Path file, String source) {
        String original = source == null ? "" : source;
        return new Eraser(file, original, null).eraseDetailed();
    }

    /// Erases TypeScript annotations and lowers enums, namespaces and parameter properties.
    ///
    /// @param file source path for diagnostics; may be virtual
    /// @param source TypeScript source
    /// @return JavaScript with the type annotations removed
    public static String eraseTypescript(Path file, String source) {
        String original = source == null ? "" : source;
        return new Eraser(file, original, null).erase();
    }

    record TypeScriptTransformResult(String code, String sourceMap) {}

    /// Tracks forward JS/TS lexical state (`STATE_REGEX_ALLOWED` / `STATE_AFTER_VALUE` / `STATE_AFTER_DOT`)
    /// together with an expression-vs-block brace stack so `}` after an object literal transitions to
    /// `STATE_AFTER_VALUE` (making a following `/` division) while `}` after a block/class/function body
    /// transitions to `STATE_REGEX_ALLOWED`.
    private static final class LexTracker {
        int state;
        private boolean exprBraceExpected;
        private int ternaryDepth;
        private boolean[] braceIsExpr = new boolean[16];
        private int[] braceTernary = new int[16];
        private int braceTop;

        LexTracker() {
            this(NekoSourceLexerBase.STATE_REGEX_ALLOWED);
        }

        LexTracker(int initialState) {
            this.state = initialState;
        }

        void reset(int newState) {
            this.state = newState;
            this.exprBraceExpected = false;
        }

        void onValue() {
            this.state = NekoSourceLexerBase.STATE_AFTER_VALUE;
            this.exprBraceExpected = false;
        }

        void onSlash(CharSequence text, int length, int slash, int skipped) {
            this.state = NekoSourceLexerBase.stateAfterSlash(text, length, slash, this.state, skipped);
            if (skipped == slash) {
                this.exprBraceExpected = true;
            } else {
                char next = text.charAt(slash + 1);
                if (next != '/' && next != '*') {
                    this.exprBraceExpected = false;
                }
            }
        }

        void onOpenBrace() {
            if (braceTop == braceIsExpr.length) {
                boolean[] nextExpr = new boolean[braceIsExpr.length * 2];
                int[] nextTernary = new int[braceTernary.length * 2];
                System.arraycopy(braceIsExpr, 0, nextExpr, 0, braceTop);
                System.arraycopy(braceTernary, 0, nextTernary, 0, braceTop);
                braceIsExpr = nextExpr;
                braceTernary = nextTernary;
            }
            braceIsExpr[braceTop] = exprBraceExpected;
            braceTernary[braceTop] = ternaryDepth;
            braceTop++;
            ternaryDepth = 0;
            state = NekoSourceLexerBase.STATE_REGEX_ALLOWED;
            exprBraceExpected = false;
        }

        void onCloseBrace() {
            boolean wasExpr = false;
            if (braceTop > 0) {
                braceTop--;
                wasExpr = braceIsExpr[braceTop];
                ternaryDepth = braceTernary[braceTop];
            }
            state = wasExpr ? NekoSourceLexerBase.STATE_AFTER_VALUE : NekoSourceLexerBase.STATE_REGEX_ALLOWED;
            exprBraceExpected = false;
        }

        void onIdentifier(CharSequence text, int start, int end) {
            int nextState = NekoSourceLexerBase.stateAfterIdentifier(text, start, end, state);
            state = nextState;
            exprBraceExpected = (nextState == NekoSourceLexerBase.STATE_REGEX_ALLOWED);
        }

        void onUpdateOperator() {
            state = NekoSourceLexerBase.STATE_AFTER_VALUE;
            exprBraceExpected = false;
        }

        void onSpreadOperator() {
            state = NekoSourceLexerBase.STATE_REGEX_ALLOWED;
            exprBraceExpected = true;
        }

        void onArrow() {
            state = NekoSourceLexerBase.STATE_REGEX_ALLOWED;
            exprBraceExpected = false;
        }

        void onChar(CharSequence text, int length, int index, char c) {
            if (Character.isWhitespace(c)) return;
            if (c == '.') {
                state = NekoSourceLexerBase.STATE_AFTER_DOT;
                exprBraceExpected = false;
                return;
            }
            if (c == ';') {
                state = NekoSourceLexerBase.STATE_REGEX_ALLOWED;
                exprBraceExpected = false;
                ternaryDepth = 0;
                return;
            }
            if (c == '?') {
                state = NekoSourceLexerBase.STATE_REGEX_ALLOWED;
                boolean prevQuestion = index > 0 && text.charAt(index - 1) == '?';
                boolean nextDot = index + 1 < length && text.charAt(index + 1) == '.';
                boolean nextQuestion = index + 1 < length && text.charAt(index + 1) == '?';
                if (prevQuestion || nextDot || nextQuestion) {
                    exprBraceExpected = prevQuestion || nextQuestion;
                } else {
                    int next = NekoSourceLexerBase.nextNonWhitespace(text, length, index + 1);
                    if (next < length) {
                        char nc = text.charAt(next);
                        if (nc != ')' && nc != ',' && nc != ':' && nc != ';') {
                            ternaryDepth++;
                        }
                    }
                    exprBraceExpected = true;
                }
                return;
            }
            if (c == ':') {
                state = NekoSourceLexerBase.STATE_REGEX_ALLOWED;
                boolean inObject = braceTop > 0 && braceIsExpr[braceTop - 1];
                if (ternaryDepth > 0) {
                    ternaryDepth--;
                    exprBraceExpected = true;
                } else {
                    exprBraceExpected = inObject;
                }
                return;
            }
            int nextState = NekoSourceLexerBase.stateAfterChar(c, state);
            state = nextState;
            exprBraceExpected = (nextState == NekoSourceLexerBase.STATE_REGEX_ALLOWED);
        }
    }

    /// Skips a JS/TS numeric literal starting at digit `start`, consuming non-decimal prefixes
    /// (`0x`/`0b`/`0o`), BigInt `n`, a single decimal point + fraction when `allowDecimalPoint` is
    /// true (so `1.` is consumed as a complete literal while `1..toString()` leaves the second `.`
    /// as member access), and an optional exponent (`e`/`E` with optional sign and digits).
    private static int skipNumberLiteral(CharSequence text, int length, int start, boolean allowDecimalPoint) {
        int i = start;
        if (allowDecimalPoint && text.charAt(i) == '0' && i + 1 < length) {
            char prefix = text.charAt(i + 1);
            if (prefix == 'x' || prefix == 'X' || prefix == 'b' || prefix == 'B' || prefix == 'o' || prefix == 'O') {
                return NekoSourceLexerBase.readIdentifierEnd(text, length, i + 2);
            }
        }
        while (i < length) {
            char c = text.charAt(i);
            if ((c >= '0' && c <= '9') || c == '_') {
                i++;
            } else {
                break;
            }
        }
        if (allowDecimalPoint && i < length && text.charAt(i) == 'n') {
            return i + 1;
        }
        if (allowDecimalPoint && i < length && text.charAt(i) == '.') {
            i++;
            while (i < length) {
                char c = text.charAt(i);
                if ((c >= '0' && c <= '9') || c == '_') {
                    i++;
                } else {
                    break;
                }
            }
        }
        if (i < length && (text.charAt(i) == 'e' || text.charAt(i) == 'E')) {
            int expStart = i + 1;
            if (expStart < length && (text.charAt(expStart) == '+' || text.charAt(expStart) == '-')) {
                expStart++;
            }
            if (expStart < length && text.charAt(expStart) >= '0' && text.charAt(expStart) <= '9') {
                i = expStart + 1;
                while (i < length) {
                    char c = text.charAt(i);
                    if ((c >= '0' && c <= '9') || c == '_') {
                        i++;
                    } else {
                        break;
                    }
                }
            }
        }
        return i;
    }

    private static final class Eraser {
        private record ClassBodyRange(int headerStart, int open, int close) {}
        private record BraceRange(int open, int close) {}

        private final Path file;
        private final String source;
        private final StringBuilder out;
        private final int length;
        private final List<ClassBodyRange> classBodies = new ArrayList<>();
        private final List<BraceRange> braceRanges = new ArrayList<>();
        private final Map<Integer, Integer> parenOpens = new HashMap<>();
        private final Map<Integer, Integer> bracketOpens = new HashMap<>();
        /** Pre-scan: The ':' at this offset is a switch case/default or label colon (must be rejected by typeAnnotationAt). */
        private final boolean[] caseOrLabelColon;
        /** Pre-scan: The offset is within an import/export value alias clause (named {...} or * as X), where 'as' is a native JS alias. */
        private final boolean[] aliasClause;

        private final String jsxMap;
        private NekoSourceMapBuilder.TypeScriptOffsets positions;

        private Eraser(Path file, String source, String jsxMap) {
            this.file = file;
            this.jsxMap = jsxMap;
            this.source = source;
            this.out = new StringBuilder(source);
            this.length = source.length();
            this.caseOrLabelColon = new boolean[length];
            this.aliasClause = new boolean[length];
            scanSourceIndex();
        }

        private NekoSourceMapBuilder.TypeScriptOffsets positions() {
            if (positions == null) positions = new NekoSourceMapBuilder.TypeScriptOffsets(source, jsxMap);
            return positions;
        }

        private TypeScriptTransformResult eraseDetailed() {
            String code = erase();
            if (positions == null && jsxMap != null) return new TypeScriptTransformResult(code, jsxMap);
            String map = code.equals(source) ? NekoSourceMapBuilder.identity(file, source, code)
                    : positions().sourceMap(file, code);
            return new TypeScriptTransformResult(code, map);
        }

        private void rewrite(int start, int end, String replacement) {
            positions().replace(start, end, replacement.length());
            out.replace(start, end, replacement);
        }

        private String erase() {
            int i = 0;
            LexTracker lex = new LexTracker();
            while (i < length) {
                char c = source.charAt(i);
                if (c == '\'' || c == '"') {
                    i = skipString(i, c);
                    lex.onValue();
                    continue;
                }
                if (c == '`') {
                    i = skipTemplate(i);
                    lex.onValue();
                    continue;
                }
                if (c == '/') {
                    int skipped = skipSlash(i, lex.state);
                    lex.onSlash(source, length, i, skipped);
                    if (skipped != i) {
                        i = skipped;
                        continue;
                    }
                    i++;
                    continue;
                }
                if (c == '=' && i + 1 < length && source.charAt(i + 1) == '>') {
                    lex.onArrow();
                    i += 2;
                    continue;
                }
                if (c == '{') {
                    lex.onOpenBrace();
                    i++;
                    continue;
                }
                if (c == '}') {
                    lex.onCloseBrace();
                    i++;
                    continue;
                }
                if (isIdentifierStart(c)) {
                    int end = readIdentifierEnd(i + 1);
                    String word = source.substring(i, end);
                    if (("interface".equals(word) || "type".equals(word)) && typeDeclAfter(end)) {
                        i = eraseTypeDeclaration(i);
                        lex.reset(NekoSourceLexerBase.STATE_REGEX_ALLOWED);
                        continue;
                    }
                    if ("abstract".equals(word)) {
                        if (startsWithKeyword(nextNonWhitespace(end), "class")) {
                            eraseRange(i, end);
                            i = end;
                        } else {
                            // Abstract members have no runtime implementation.
                            int memberEnd = statementOrBlockDeclarationEnd(i);
                            eraseRange(i, memberEnd);
                            i = memberEnd;
                        }
                        lex.reset(NekoSourceLexerBase.STATE_REGEX_ALLOWED);
                        continue;
                    }
                    // Leave enums and namespaces for the transformation pass.
                    if ("declare".equals(word)) {
                        i = eraseDeclare(i);
                        lex.reset(NekoSourceLexerBase.STATE_REGEX_ALLOWED);
                        continue;
                    }
                    if ("import".equals(word)) {
                        int binding = skipTrivia(end);
                        if (startsWithKeyword(binding, "type")) {
                            int after = skipTrivia(binding + 4);
                            if (startsWithKeyword(after, "from") && moduleStringAt(skipTrivia(after + 4))) {
                                i = after;
                                continue;
                            }
                            if (after < length && source.charAt(after) != ',') {
                                i = eraseModuleStatement(i);
                                lex.reset(NekoSourceLexerBase.STATE_REGEX_ALLOWED);
                                continue;
                            }
                        }
                    }
                    if ("export".equals(word) && typeExportAfter(end)) {
                        i = eraseExportTypeDeclaration(i);
                        lex.reset(NekoSourceLexerBase.STATE_REGEX_ALLOWED);
                        continue;
                    }
                    if ("export".equals(word) && startsWithKeyword(nextNonWhitespace(end), "declare")) {
                        // export declare const/function/...: The entire statement is an environment declaration; erase the whole sentence including 'export'.
                        // (Erasing only 'declare' would leave a naked 'export' + uninitialized declaration -> SyntaxError).
                        int end2 = statementOrBlockDeclarationEnd(i);
                        eraseRange(i, end2);
                        i = end2;
                        lex.reset(NekoSourceLexerBase.STATE_REGEX_ALLOWED);
                        continue;
                    }
                    if ("import".equals(word) || "export".equals(word)) {
                        int brace = namedClauseBrace(end);
                        if (brace >= 0) {
                            i = eraseInlineTypeSpecifiers(brace);
                            lex.reset(NekoSourceLexerBase.STATE_REGEX_ALLOWED);
                            continue;
                        }
                    }
                    if ("implements".equals(word)) {
                        i = eraseImplements(i, end);
                        lex.reset(NekoSourceLexerBase.STATE_REGEX_ALLOWED);
                        continue;
                    }
                    if ("as".equals(word) || "satisfies".equals(word)) {
                        i = eraseAssertion(i, end);
                        lex.onValue();
                        continue;
                    }
                    if ("function".equals(word)) {
                        int overloadEnd = functionOverloadEnd(end);
                        if (overloadEnd > 0) {
                            eraseRange(i, overloadEnd);
                            i = overloadEnd;
                            lex.reset(NekoSourceLexerBase.STATE_REGEX_ALLOWED);
                            continue;
                        }
                    }
                    int overloadEnd = methodOverloadEnd(i, end);
                    if (overloadEnd > 0) {
                        eraseRange(i, overloadEnd);
                        i = overloadEnd;
                        lex.reset(NekoSourceLexerBase.STATE_REGEX_ALLOWED);
                        continue;
                    }
                    lex.onIdentifier(source, i, end);
                    i = end;
                    continue;
                }
                if (c == '<' && genericTypeArgumentsAt(i)) {
                    int end = matchingAngle(i);
                    eraseRange(i, end + 1);
                    i = end + 1;
                    continue;
                }
                if (c == ':' && typeAnnotationAt(i)) {
                    int end = typeAnnotationEnd(i + 1);
                    // Optional parameter 'name?: T' -> also erase '?'
                    int q = previousNonWhitespace(i - 1);
                    int start = (q >= 0 && source.charAt(q) == '?') ? q : i;
                    int thisParameter = thisParameterStart(i);
                    if (thisParameter >= 0) {
                        start = thisParameter;
                        int comma = nextNonWhitespace(end);
                        if (comma < length && source.charAt(comma) == ',') end = comma + 1;
                    }
                    eraseRange(start, end);
                    i = end;
                    continue;
                }
                if (c == '!') {
                    if (definiteAssignmentAt(i)) {
                        eraseRange(i, i + 1);
                        // Lookahead reads the original `x!: T`, so handle the type here before
                        // `typeAnnotationAt` sees the `!` immediately before the colon.
                        int colon = nextNonWhitespace(i + 1);
                        if (colon < length && source.charAt(colon) == ':') {
                            int tend = typeAnnotationEnd(colon + 1);
                            eraseRange(colon, tend);
                            i = tend;
                        } else {
                            i++;
                        }
                        continue;
                    }
                    if (nonNullAssertionAt(i)) {
                        eraseRange(i, i + 1);
                        i++;
                        continue;
                    }
                }
                if (c == '?' && bareOptionalParameterAt(i)) {
                    // Naked optional parameter 'b?' (when there is no ': T' annotation, '?' is not erased by anyone; if it remains, it is a syntax error).
                    eraseRange(i, i + 1);
                    i++;
                    continue;
                }
                if (c >= '0' && c <= '9') {
                    i = skipNumberLiteral(source, length, i, lex.state != NekoSourceLexerBase.STATE_AFTER_DOT);
                    lex.onValue();
                    continue;
                }
                if (NekoSourceLexerBase.isUpdateOperator(source, length, i)) {
                    lex.onUpdateOperator();
                    i += 2;
                    continue;
                }
                if (NekoSourceLexerBase.isSpreadOperator(source, length, i)) {
                    lex.onSpreadOperator();
                    i += 3;
                    continue;
                }
                lex.onChar(source, length, i, c);
                i++;
            }
            transform();
            return out.toString();
        }

        // ===== Stage 0: Unified source structure, class-body, and delimiter pre-scan =====

        /// Performs a single linear forward scan over `source` to populate all pre-scan indices:
        /// - `caseOrLabelColon`: `:` tokens belonging to `case`/`default` or statement labels
        ///   (so `typeAnnotationAt` does not mistake them for type annotations);
        /// - `aliasClause`: `import`/`export` value alias clauses (`{ A as B }`, `* as X`) where
        ///   `as` is native JS syntax rather than a TypeScript type assertion;
        /// - `braceRanges`, `parenOpens`, `bracketOpens`: matched `{ ... }`, `( ... )`, `[ ... ]` spans;
        /// - `classBodies`: matched `class ... { ... }` header/body spans resolved on brace close
        ///   without rescanning class bodies.
        private void scanSourceIndex() {
            boolean statementHead = true;
            int structureSkipUntil = 0;
            int[] braceOpens = new int[16];
            int braceTop = 0;
            ArrayDeque<Integer> parentheses = new ArrayDeque<>();
            ArrayDeque<Integer> brackets = new ArrayDeque<>();
            Map<Integer, Integer> classHeaderByOpen = new HashMap<>();
            LexTracker lex = new LexTracker();
            var headers = source.indexOf('@') < 0 ? null : new NekoSourceLexerBase.ControlHeaders();
            int i = 0;
            while (i < length) {
                char c = source.charAt(i);
                if (c == '\'' || c == '"') {
                    i = skipString(i, c);
                    lex.onValue();
                    statementHead = false;
                    continue;
                }
                if (c == '@') rejectDecorator(i);
                if (c == '`') {
                    i = headers == null ? skipTemplate(i)
                            : NekoSourceLexerBase.skipTemplate(source, length, i, this::rejectDecorator);
                    lex.onValue();
                    statementHead = false;
                    continue;
                }
                if (c == '/') {
                    int skipped = skipSlash(i, lex.state);
                    lex.onSlash(source, length, i, skipped);
                    if (skipped != i) {
                        char next = source.charAt(i + 1);
                        if (next != '/' && next != '*') statementHead = false;
                        i = skipped;
                        continue;
                    }
                    statementHead = false;
                    i++;
                    continue;
                }
                if (c == '=' && i + 1 < length && source.charAt(i + 1) == '>') {
                    lex.onArrow();
                    statementHead = false;
                    i += 2;
                    continue;
                }
                if (c == '{') {
                    if (braceTop == braceOpens.length) {
                        int[] expanded = new int[braceOpens.length * 2];
                        System.arraycopy(braceOpens, 0, expanded, 0, braceTop);
                        braceOpens = expanded;
                    }
                    braceOpens[braceTop++] = i;
                    if (i >= structureSkipUntil) statementHead = true;
                    lex.onOpenBrace();
                    i++;
                    continue;
                }
                if (c == '}') {
                    if (braceTop > 0) {
                        int open = braceOpens[--braceTop];
                        braceRanges.add(new BraceRange(open, i));
                        Integer headerStart = classHeaderByOpen.remove(open);
                        if (headerStart != null) {
                            classBodies.add(new ClassBodyRange(headerStart, open, i));
                        }
                    }
                    if (i >= structureSkipUntil) statementHead = true;
                    lex.onCloseBrace();
                    i++;
                    continue;
                }
                if (c == '[') brackets.push(i);
                if (c == ']' && !brackets.isEmpty()) bracketOpens.put(i, brackets.pop());
                if (c == '(') {
                    parentheses.push(i);
                    if (headers != null) headers.open();
                    statementHead = false;
                    lex.onChar(source, length, i, c);
                    i++;
                    continue;
                }
                if (c == ')') {
                    if (!parentheses.isEmpty()) parenOpens.put(i, parentheses.pop());
                    statementHead = false;
                    lex.onChar(source, length, i, c);
                    if (headers != null && headers.closesHeader()) {
                        lex.reset(NekoSourceLexerBase.STATE_REGEX_ALLOWED);
                    }
                    i++;
                    continue;
                }
                if (isIdentifierStart(c)) {
                    int end = readIdentifierEnd(i + 1);
                    int wordLen = end - i;
                    if (lex.state != NekoSourceLexerBase.STATE_AFTER_DOT
                            && wordLen == 5
                            && startsWithKeyword(i, "class")) {
                        int bodyOpen = classBodyOpenAfter(end);
                        if (bodyOpen >= 0) {
                            classHeaderByOpen.put(bodyOpen, i);
                        }
                    }
                    if (i >= structureSkipUntil && statementHead) {
                        if (wordLen == 6 && (startsWithKeyword(i, "import") || startsWithKeyword(i, "export"))) {
                            structureSkipUntil = Math.max(structureSkipUntil, markAliasClauses(end));
                            statementHead = false;
                        } else if (wordLen == 4 && startsWithKeyword(i, "case")) {
                            int colon = findCaseColon(end);
                            if (colon >= 0) caseOrLabelColon[colon] = true;
                            statementHead = false;
                        } else if (wordLen == 7 && startsWithKeyword(i, "default")) {
                            int p = nextNonWhitespace(end);
                            if (p < length && source.charAt(p) == ':') caseOrLabelColon[p] = true;
                            statementHead = false;
                        } else {
                            int p = nextNonWhitespace(end);
                            if (p < length && source.charAt(p) == ':' && labelStatementAfter(p + 1)) {
                                caseOrLabelColon[p] = true;
                            }
                            statementHead = false;
                        }
                    }
                    if (headers != null && headers.onIdentifier(source, length, i, end, lex.state)) {
                        lex.reset(NekoSourceLexerBase.STATE_REGEX_ALLOWED);
                    } else {
                        lex.onIdentifier(source, i, end);
                    }
                    i = end;
                    continue;
                }
                if (c >= '0' && c <= '9') {
                    i = skipNumberLiteral(source, length, i, lex.state != NekoSourceLexerBase.STATE_AFTER_DOT);
                    lex.onValue();
                    statementHead = false;
                    continue;
                }
                if (NekoSourceLexerBase.isUpdateOperator(source, length, i)) {
                    lex.onUpdateOperator();
                    statementHead = false;
                    i += 2;
                    continue;
                }
                if (NekoSourceLexerBase.isSpreadOperator(source, length, i)) {
                    lex.onSpreadOperator();
                    statementHead = false;
                    i += 3;
                    continue;
                }
                // Reset the statement header at statement boundaries; blanks (space/Tab/\r) maintain the current state--in "{\n  case",
                // the indentation spaces after a newline cannot consume the statement header flag.
                if (i >= structureSkipUntil) {
                    if (c == ';' || c == '\n') {
                        statementHead = true;
                    } else if (!Character.isWhitespace(c)) {
                        statementHead = false;
                    }
                }
                lex.onChar(source, length, i, c);
                i++;
            }
            classBodies.sort((left, right) -> Integer.compare(left.open(), right.open()));
            braceRanges.sort((left, right) -> Integer.compare(left.open(), right.open()));
        }

        private void rejectDecorator(int at) {
            throw unsupported("decorator (@)", at);
        }

        /** The label colon must be followed by a loop/switch/if/try statement header (full word match; only break/continue targets require labels). */
        private boolean labelStatementAfter(int from) {
            int i = nextNonWhitespace(from);
            if (i >= length || !isIdentifierStart(source.charAt(i))) return false;
            int end = readIdentifierEnd(i + 1);
            String word = source.substring(i, end);
            return word.equals("for") || word.equals("while") || word.equals("do")
                || word.equals("switch") || word.equals("if") || word.equals("try");
        }

        /**
         * Scans for a matching ':' after the 'case' keyword (skipping strings/templates/content within parentheses; ternary '?:' depth 0 pairing count,
         * excluding '?.' and '??'). If {@code ;}/{@code {} is encountered, the input form is abnormal; return -1 and do not treat it as a case.
         */
        private int findCaseColon(int from) {
            int parenDepth = 0, ternary = 0, i = from;
            int lexState = NekoSourceLexerBase.STATE_REGEX_ALLOWED;
            while (i < length) {
                char c = source.charAt(i);
                if (c == '\'' || c == '"') {
                    i = skipString(i, c);
                    lexState = NekoSourceLexerBase.STATE_AFTER_VALUE;
                    continue;
                }
                if (c == '`') {
                    i = skipTemplate(i);
                    lexState = NekoSourceLexerBase.STATE_AFTER_VALUE;
                    continue;
                }
                if (c == '/') {
                    int skipped = skipSlash(i, lexState);
                    lexState = NekoSourceLexerBase.stateAfterSlash(source, length, i, lexState, skipped);
                    if (skipped != i) { i = skipped; continue; }
                    i++;
                    continue;
                }
                if (c == '(' || c == '[') {
                    parenDepth++;
                    lexState = NekoSourceLexerBase.STATE_REGEX_ALLOWED;
                    i++;
                    continue;
                }
                if (c == ')' || c == ']') {
                    if (parenDepth > 0) parenDepth--;
                    lexState = NekoSourceLexerBase.STATE_AFTER_VALUE;
                    i++;
                    continue;
                }
                if (c == '?' && parenDepth == 0
                        && !(i + 1 < length && (source.charAt(i + 1) == '.' || source.charAt(i + 1) == '?'))) {
                    ternary++;
                    lexState = NekoSourceLexerBase.STATE_REGEX_ALLOWED;
                    i++;
                    continue;
                }
                if (c == ':' && parenDepth == 0) {
                    if (ternary > 0) {
                        ternary--;
                        lexState = NekoSourceLexerBase.STATE_REGEX_ALLOWED;
                        i++;
                        continue;
                    }
                    return i;
                }
                if (c == ';' || c == '{') return -1;
                if (isIdentifierStart(c)) {
                    int end = readIdentifierEnd(i + 1);
                    lexState = NekoSourceLexerBase.stateAfterIdentifier(source, i, end, lexState);
                    i = end;
                    continue;
                }
                if (c >= '0' && c <= '9') {
                    i = skipNumberLiteral(source, length, i, lexState != NekoSourceLexerBase.STATE_AFTER_DOT);
                    lexState = NekoSourceLexerBase.STATE_AFTER_VALUE;
                    continue;
                }
                if (NekoSourceLexerBase.isUpdateOperator(source, length, i)) {
                    lexState = NekoSourceLexerBase.STATE_AFTER_VALUE;
                    i += 2;
                    continue;
                }
                if (NekoSourceLexerBase.isSpreadOperator(source, length, i)) {
                    lexState = NekoSourceLexerBase.STATE_REGEX_ALLOWED;
                    i += 3;
                    continue;
                }
                lexState = NekoSourceLexerBase.stateAfterChar(c, lexState);
                i++;
            }
            return -1;
        }

        /**
         * Marks value alias clauses in import/export statements (named {...} and {@code * as X}) as
         * aliasClause. Scanning stops at a declaration body (keywords like {@code =}/{@code (}/
         * const/function/class/default): {@code export const x = y as any}'s 'as' is still a type
         * assertion and must be erased as usual.
         */
        private int markAliasClauses(int from) {
            int i = from;
            int lexState = NekoSourceLexerBase.STATE_REGEX_ALLOWED;
            while (i < length) {
                char c = source.charAt(i);
                if (c == '\'' || c == '"') {
                    i = skipString(i, c);
                    lexState = NekoSourceLexerBase.STATE_AFTER_VALUE;
                    continue;
                }
                if (c == '`') {
                    i = skipTemplate(i);
                    lexState = NekoSourceLexerBase.STATE_AFTER_VALUE;
                    continue;
                }
                if (c == '/') {
                    int skipped = skipSlash(i, lexState);
                    lexState = NekoSourceLexerBase.stateAfterSlash(source, length, i, lexState, skipped);
                    if (skipped != i) { i = skipped; continue; }
                    i++;
                    continue;
                }
                if (c == '{') {
                    int close = matchingCloseBracket(i, '{', '}');
                    if (close < 0) return i;
                    for (int k = i; k <= close; k++) aliasClause[k] = true;
                    i = close + 1;
                    lexState = NekoSourceLexerBase.STATE_REGEX_ALLOWED;
                    continue;
                }
                if (c == '*') {
                    int asKw = nextNonWhitespace(i + 1);
                    if (asKw >= 0 && asKw + 2 <= length && startsWithKeyword(asKw, "as")) {
                        int name = nextNonWhitespace(asKw + 2);
                        if (name < length && isIdentifierStart(source.charAt(name))) {
                            int nameEnd = readIdentifierEnd(name + 1);
                            for (int k = i; k < nameEnd; k++) aliasClause[k] = true;
                            i = nameEnd;
                            lexState = NekoSourceLexerBase.STATE_AFTER_VALUE;
                            continue;
                        }
                    }
                    lexState = NekoSourceLexerBase.STATE_REGEX_ALLOWED;
                    i++;
                    continue;
                }
                if (isIdentifierStart(c)) {
                    int end = readIdentifierEnd(i + 1);
                    String word = source.substring(i, end);
                    if (word.equals("from") || word.equals("type")) {
                        lexState = NekoSourceLexerBase.STATE_AFTER_VALUE;
                        i = end;
                        continue;
                    }
                    // After default/declaration keywords is the value area (which may contain 'as' assertions); the alias clause has ended.
                    if (word.equals("default") || word.equals("const") || word.equals("let")
                            || word.equals("var") || word.equals("function") || word.equals("class")
                            || word.equals("async") || word.equals("abstract") || word.equals("enum")
                            || word.equals("interface") || word.equals("namespace") || word.equals("module")) {
                        return i;
                    }
                    lexState = NekoSourceLexerBase.stateAfterIdentifier(source, i, end, lexState);
                    i = end;
                    continue;
                }
                if (c == '=' || c == '(') return i;
                if (c == ';' || c == '\n') return i + 1;
                if (c >= '0' && c <= '9') {
                    i = skipNumberLiteral(source, length, i, lexState != NekoSourceLexerBase.STATE_AFTER_DOT);
                    lexState = NekoSourceLexerBase.STATE_AFTER_VALUE;
                    continue;
                }
                if (NekoSourceLexerBase.isUpdateOperator(source, length, i)) {
                    lexState = NekoSourceLexerBase.STATE_AFTER_VALUE;
                    i += 2;
                    continue;
                }
                if (NekoSourceLexerBase.isSpreadOperator(source, length, i)) {
                    lexState = NekoSourceLexerBase.STATE_REGEX_ALLOWED;
                    i += 3;
                    continue;
                }
                lexState = NekoSourceLexerBase.stateAfterChar(c, lexState);
                i++;
            }
            return i;
        }

        // ===== Stage 2: Transformation (enum/namespace/parameter properties)——Replace on 'out', changing length; source map line numbers may shift =====

       private void transform() {
           transformEnums();
           transformNamespaces();
           transformParameterProperties();
            transformClassMemberModifiers();
       }

        // ---- Erase visibility modifiers before class fields/methods (keep 'static'; JS class fields do not support public/private/protected/readonly/abstract/override) ----
        private void transformClassMemberModifiers() {
            int i = 0;
            LexTracker lex = new LexTracker();
            while (i < out.length()) {
                int len = out.length();
                char c = out.charAt(i);
                if (c == '\'' || c == '"') {
                    i = NekoSourceLexerBase.skipString(out, len, i, c);
                    lex.onValue();
                    continue;
                }
                if (c == '`') {
                    i = NekoSourceLexerBase.skipTemplate(out, len, i);
                    lex.onValue();
                    continue;
                }
                if (c == '/') {
                    int skipped = NekoSourceLexerBase.skipSlash(out, len, i, lex.state);
                    lex.onSlash(out, len, i, skipped);
                    if (skipped != i) { i = skipped; continue; }
                    i++;
                    continue;
                }
                if (c == '=' && i + 1 < len && out.charAt(i + 1) == '>') {
                    lex.onArrow();
                    i += 2;
                    continue;
                }
                if (c == '{') {
                    lex.onOpenBrace();
                    i++;
                    continue;
                }
                if (c == '}') {
                    lex.onCloseBrace();
                    i++;
                    continue;
                }
                if (isIdentifierStart(c)) {
                    int end = NekoSourceLexerBase.readIdentifierEnd(out, len, i + 1);
                    if (end - i == 5 && NekoSourceLexerBase.startsWithKeyword(out, len, i, "class")) {
                        int after = NekoSourceLexerBase.skipCommentOrWhitespace(out, len, end);
                        if (lex.state != NekoSourceLexerBase.STATE_AFTER_DOT
                                && after < len
                                && (out.charAt(after) == '{' || isIdentifierStart(out.charAt(after)))) {
                            i = eraseClassModifiers(end);
                            lex.reset(NekoSourceLexerBase.STATE_REGEX_ALLOWED);
                            continue;
                        }
                    }
                    lex.onIdentifier(out, i, end);
                    i = end;
                    continue;
                }
                if (c >= '0' && c <= '9') {
                    i = skipNumberLiteral(out, len, i, lex.state != NekoSourceLexerBase.STATE_AFTER_DOT);
                    lex.onValue();
                    continue;
                }
                if (NekoSourceLexerBase.isUpdateOperator(out, len, i)) {
                    lex.onUpdateOperator();
                    i += 2;
                    continue;
                }
                if (NekoSourceLexerBase.isSpreadOperator(out, len, i)) {
                    lex.onSpreadOperator();
                    i += 3;
                    continue;
                }
                lex.onChar(out, len, i, c);
                i++;
            }
        }

        /// Locates the class body and erases the member modifiers within it; returns the position after the class body ends.
        private int eraseClassModifiers(int afterClass) {
            int i = NekoSourceLexerBase.nextNonWhitespace(out, out.length(), afterClass);
            int braceOpen = -1;
            while (i < out.length()) {
                char c = out.charAt(i);
                if (c == '\'' || c == '"') { i = NekoSourceLexerBase.skipString(out, out.length(), i, c); continue; }
                if (c == '`') { i = NekoSourceLexerBase.skipTemplate(out, out.length(), i); continue; }
                if (c == '/' && i + 1 < out.length() && out.charAt(i + 1) == '/') { i = NekoSourceLexerBase.skipLineComment(out, out.length(), i + 2); continue; }
                if (c == '/' && i + 1 < out.length() && out.charAt(i + 1) == '*') { i = NekoSourceLexerBase.skipBlockComment(out, out.length(), i + 2); continue; }
                if (c == '{') { braceOpen = i; break; }
                if (c == ';' || c == '\n') return i + 1; // 'declare class' without body
                i++;
            }
            if (braceOpen < 0) return out.length();
            int braceClose = matchingBrace(out, braceOpen);
            if (braceClose < 0) return out.length();
            eraseClassMemberModifiers(braceOpen + 1, braceClose);
            return braceClose + 1;
        }

        /// Erases public/private/protected/readonly/abstract/override within a class body (at depth=0); keeps 'static'.
        private void eraseClassMemberModifiers(int bodyStart, int bodyEnd) {
            int i = bodyStart;
            int depth = 0;
            while (i < bodyEnd) {
                char c = out.charAt(i);
                if (c == '\'' || c == '"') { i = NekoSourceLexerBase.skipString(out, bodyEnd, i, c); continue; }
                if (c == '`') { i = NekoSourceLexerBase.skipTemplate(out, bodyEnd, i); continue; }
                if (c == '/' && i + 1 < bodyEnd && out.charAt(i + 1) == '/') { i = NekoSourceLexerBase.skipLineComment(out, bodyEnd, i + 2); continue; }
                if (c == '/' && i + 1 < bodyEnd && out.charAt(i + 1) == '*') { i = NekoSourceLexerBase.skipBlockComment(out, bodyEnd, i + 2); continue; }
                if (c == '{' || c == '(' || c == '[') { depth++; i++; continue; }
                if (c == '}' || c == ')' || c == ']') { if (depth > 0) depth--; i++; continue; }
                if (depth == 0 && isIdentifierStart(c)) {
                    int end = NekoSourceLexerBase.readIdentifierEnd(out, bodyEnd, i);
                    String word = out.substring(i, end);
                    if (isClassMemberModifier(word)) eraseOutRange(i, end);
                    i = end;
                    continue;
                }
                i++;
            }
        }

        private static boolean isClassMemberModifier(String w) {
            return w.equals("public") || w.equals("private") || w.equals("protected")
                || w.equals("readonly") || w.equals("abstract") || w.equals("override");
        }

        private void eraseOutRange(int start, int end) {
            for (int i = start; i < end; i++) {
                char c = out.charAt(i);
                if (c != '\n' && c != '\r') out.setCharAt(i, ' ');
            }
        }

        // ---- enum (including const enum) -> IIFE object (bidirectional numeric mapping / unidirectional string) ----
        private void transformEnums() {
            if (out.indexOf("enum") >= 0) transformDeclarations(true);
        }

        /// Scan declarations in their lexical scope, never inside a literal or after a dot.
        private void transformDeclarations(boolean enums) {
            ArrayDeque<Set<String>> scopes = new ArrayDeque<>();
            scopes.push(new HashSet<>());
            LexTracker lex = new LexTracker();
            int i = 0, limit = out.length();
            while (i < limit) {
                char c = out.charAt(i);
                if (c == '\'' || c == '"' || c == '`') {
                    i = c == '`' ? NekoSourceLexerBase.skipTemplate(out, limit, i)
                            : NekoSourceLexerBase.skipString(out, limit, i, c);
                    lex.onValue();
                    continue;
                }
                if (c == '/') {
                    int skipped = NekoSourceLexerBase.skipSlash(out, limit, i, lex.state);
                    lex.onSlash(out, limit, i, skipped);
                    i = skipped == i ? i + 1 : skipped;
                    continue;
                }
                if (c == '{') {
                    lex.onOpenBrace();
                    if (!enums) scopes.push(new HashSet<>());
                } else if (c == '}') {
                    lex.onCloseBrace();
                    if (scopes.size() > 1) scopes.pop();
                } else if (isIdentifierStart(c)) {
                    int end = NekoSourceLexerBase.readIdentifierEnd(out, limit, i + 1);
                    if (lex.state != NekoSourceLexerBase.STATE_AFTER_DOT) {
                        boolean declaration = enums
                                ? NekoSourceLexerBase.startsWithKeyword(out, limit, i, "enum")
                                    || NekoSourceLexerBase.startsWithKeyword(out, limit, i, "const")
                                    && NekoSourceLexerBase.startsWithKeyword(out, limit,
                                            NekoSourceLexerBase.skipCommentOrWhitespace(out, limit, end), "enum")
                                : NekoSourceLexerBase.startsWithKeyword(out, limit, i, "namespace")
                                    || NekoSourceLexerBase.startsWithKeyword(out, limit, i, "module");
                        if (declaration) {
                            i = enums ? transformOneEnum(i) : transformOneNamespace(i, scopes.peek());
                            limit = out.length();
                            lex.reset(NekoSourceLexerBase.STATE_REGEX_ALLOWED);
                            continue;
                        }
                        if (!enums && (NekoSourceLexerBase.startsWithKeyword(out, limit, i, "class")
                                || NekoSourceLexerBase.startsWithKeyword(out, limit, i, "function")
                                || NekoSourceLexerBase.startsWithKeyword(out, limit, i, "var"))) {
                            int prev = NekoSourceLexerBase.previousNonWhitespace(out, limit, i - 1);
                            if (prev < 0 || "=(:,[".indexOf(out.charAt(prev)) < 0) {
                                int name = NekoSourceLexerBase.skipCommentOrWhitespace(out, limit, end);
                                scopes.peek().add(out.substring(name, NekoSourceLexerBase.readIdentifierEnd(out, limit, name)));
                            }
                        }
                    }
                    lex.onIdentifier(out, i, end);
                    i = end;
                    continue;
                } else if (c >= '0' && c <= '9') {
                    i = skipNumberLiteral(out, limit, i, lex.state != NekoSourceLexerBase.STATE_AFTER_DOT);
                    lex.onValue();
                    continue;
                } else if (NekoSourceLexerBase.isUpdateOperator(out, limit, i)) {
                    lex.onUpdateOperator();
                    i += 2;
                    continue;
                } else if (NekoSourceLexerBase.isSpreadOperator(out, limit, i)) {
                    lex.onSpreadOperator();
                    i += 3;
                    continue;
                } else if (c == '=' && i + 1 < limit && out.charAt(i + 1) == '>') {
                    lex.onArrow();
                    i += 2;
                    continue;
                } else {
                    lex.onChar(out, limit, i, c);
                }
                i++;
            }
        }

        private int transformOneEnum(int start) {
            int i = start;
            if (NekoSourceLexerBase.startsWithKeyword(out, out.length(), i, "const")) {
                i = NekoSourceLexerBase.skipCommentOrWhitespace(out, out.length(), i + 5);
            }
            int nameStart = NekoSourceLexerBase.skipCommentOrWhitespace(out, out.length(), i + 4);
            i = NekoSourceLexerBase.readIdentifierEnd(out, out.length(), nameStart);
            if (nameStart == i) return start + 4;
            String name = out.substring(nameStart, i);
            int braceOpen = NekoSourceLexerBase.skipCommentOrWhitespace(out, out.length(), i);
            if (braceOpen >= out.length() || out.charAt(braceOpen) != '{') return start + 4;
            int braceClose = matchingBrace(out, braceOpen);
            if (braceClose < 0) return out.length();
            String body = out.substring(braceOpen + 1, braceClose);
            String iife = generateEnumIife(name, parseEnumMembers(body, braceOpen + 1));
            rewrite(start, braceClose + 1, iife);
            return start + iife.length();
        }

        /// @param valueStart authored offset of the member value, or `-1` when the member has no
        ///                   value or its position could not be established. Diagnostics use it
        ///                   instead of searching the file for a coincidental token match.
        private record EnumMember(String key, String valueExpr, int valueStart) {}

        private List<EnumMember> parseEnumMembers(String body, int bodyStart) {
            List<EnumMember> members = new ArrayList<>();
            int n = body.length();
            int i = NekoSourceLexerBase.skipCommentOrWhitespace(body, n, 0);
            while (i < n) {
                char c = body.charAt(i);
                int start = i;
                String key;
                if (c == '\'' || c == '"') {
                    i = NekoSourceLexerBase.skipString(body, n, i, c);
                    key = body.substring(start, i);
                } else {
                    i = NekoSourceLexerBase.readIdentifierEnd(body, n, i);
                    if (start == i) throw diagnostic("Expected TypeScript enum member name in " + file, bodyStart + i);
                    key = "\"" + body.substring(start, i) + "\"";
                }
                i = NekoSourceLexerBase.skipCommentOrWhitespace(body, n, i);
                if (i < n && body.charAt(i) == '=') {
                    int value = NekoSourceLexerBase.skipCommentOrWhitespace(body, n, i + 1);
                    int end = enumInitializerEnd(body, value);
                    if (end == value) throw diagnostic("Expected TypeScript enum initializer in " + file, bodyStart + value);
                    members.add(new EnumMember(key, body.substring(value, end), bodyStart + value));
                    i = NekoSourceLexerBase.skipCommentOrWhitespace(body, n, end);
                } else {
                    members.add(new EnumMember(key, null, -1));
                }
                if (i == n) break;
                if (body.charAt(i) != ',') throw diagnostic("Expected ',' after TypeScript enum member in " + file, bodyStart + i);
                i = NekoSourceLexerBase.skipCommentOrWhitespace(body, n, i + 1);
            }
            return members;
        }

        /// Stop at the last token before a top-level comma, excluding trailing comments.
        private static int enumInitializerEnd(String body, int start) {
            int n = body.length(), i = start, end = start;
            while (i < n && body.charAt(i) != ',') {
                char c = body.charAt(i);
                if (c == '\'' || c == '"') i = NekoSourceLexerBase.skipString(body, n, i, c);
                else if (c == '`') i = NekoSourceLexerBase.skipTemplate(body, n, i);
                else if (c == '/') i = Math.max(i + 1, NekoSourceLexerBase.skipSlash(body, n, i));
                else if (c == '(' || c == '[' || c == '{') {
                    int close = matchingDelimiter(body, i, c, c == '(' ? ')' : c == '[' ? ']' : '}');
                    if (close < 0) return n;
                    i = close + 1;
                } else {
                    i++;
                }
                end = i;
                i = NekoSourceLexerBase.skipCommentOrWhitespace(body, n, i);
            }
            return end;
        }

        private String generateEnumIife(String name, List<EnumMember> members) {
            StringBuilder sb = new StringBuilder();
            sb.append("var ").append(name).append("; (function (").append(name).append(") { ");
            Map<String, Boolean> stringMembers = new HashMap<>();
            double next = 0;
            String previousComputed = null;
            for (EnumMember member : members) {
                String key = member.key();
                String value = member.valueExpr();
                boolean isString = false;
                if (value == null) {
                    value = previousComputed == null ? formatEnumNumber(next++) : name + "[" + previousComputed + "] + 1";
                    if (previousComputed != null) previousComputed = key;
                } else if (isNumberLit(value)) {
                    double number;
                    try {
                        number = parseNumberLit(value);
                    } catch (NumberFormatException e) {
                        throw badEnumNumberLiteral(value, member.valueStart());
                    }
                    value = formatEnumNumber(number);
                    previousComputed = null;
                    next = number + 1;
                } else if (looksLikeNumberLiteral(value)) {
                    throw badEnumNumberLiteral(value, member.valueStart());
                } else {
                    value = qualifyEnumReferences(value, name, stringMembers);
                    isString = isStringLit(value) || (value.startsWith(name + ".")
                            && Boolean.TRUE.equals(stringMembers.get(value.substring(name.length() + 1))));
                    previousComputed = isString ? null : key;
                }
                stringMembers.put(key.substring(1, key.length() - 1), isString);
                if (!isString) sb.append(name).append('[');
                sb.append(name).append('[').append(key).append("] = ").append(value);
                if (!isString) sb.append("] = ").append(key);
                sb.append("; ");
            }
            sb.append("})(").append(name).append(" || (").append(name).append(" = {}));");
            return sb.toString();
        }

        /// Resolve references in constant expressions, not property names or nested bindings.
        private String qualifyEnumReferences(String value, String name, Map<String, Boolean> members) {
            if (members.isEmpty()) return value;
            int n = value.length(), copied = 0;
            StringBuilder result = new StringBuilder();
            boolean property = false;
            for (int i = 0; i < n; ) {
                i = NekoSourceLexerBase.skipCommentOrWhitespace(value, n, i);
                if (i == n) break;
                char c = value.charAt(i);
                if (isIdentifierStart(c)) {
                    int end = NekoSourceLexerBase.readIdentifierEnd(value, n, i);
                    String word = value.substring(i, end);
                    if (!property && members.containsKey(word)) {
                        result.append(value, copied, i).append(name).append('.');
                        copied = i;
                    }
                    i = end;
                } else if (c >= '0' && c <= '9') {
                    i = skipNumberLiteral(value, n, i, !property);
                } else if (c == '\'' || c == '"') {
                    i = NekoSourceLexerBase.skipString(value, n, i, c);
                } else if (c == '/' && NekoSourceLexerBase.skipSlash(value, n, i) > i) {
                    return value;
                } else if (".()~+-*/%&|^<>".indexOf(c) >= 0) {
                    i++;
                } else {
                    return value;
                }
                property = c == '.';
            }
            return result.isEmpty() ? value : result.append(value, copied, n).toString();
        }

        private boolean isStringLit(String v) { return !v.isEmpty() && (v.charAt(0) == '"' || v.charAt(0) == '\''); }

        private boolean isNumberLit(String v) {
            // Allow a sign and optional `n` suffix on decimal and radix-prefixed literals.
            if (v.isEmpty()) return false;
            String core = v;
            if (core.charAt(0) == '+' || core.charAt(0) == '-') core = core.substring(1);
            if (core.isEmpty() || core.equals("n")) return false;
            if (core.endsWith("n")) core = core.substring(0, core.length() - 1);
            if (core.isEmpty()) return false;
            String lower = core.toLowerCase();
            if (lower.startsWith("0x")) return lower.length() > 2 && lower.substring(2).chars().allMatch(c -> (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'));
            if (lower.startsWith("0o")) return lower.length() > 2 && lower.substring(2).chars().allMatch(c -> c >= '0' && c <= '7');
            if (lower.startsWith("0b")) return lower.length() > 2 && lower.substring(2).chars().allMatch(c -> c == '0' || c == '1');
            // decimal int/float with optional exponent (single optional `.` between digits)
            boolean seenDigit = false;
            boolean seenDot = false;
            boolean seenExp = false;
            boolean seenExpDigit = false;
            for (int i = 0; i < core.length(); i++) {
                char c = core.charAt(i);
                if (c >= '0' && c <= '9') {
                    seenDigit = true;
                    if (seenExp) seenExpDigit = true;
                    continue;
                }
                if (c == '.' && !seenDot && !seenExp) { seenDot = true; continue; }
                if ((c == 'e' || c == 'E') && seenDigit && !seenExp) {
                    seenExp = true;
                    if (i + 1 < core.length() && (core.charAt(i + 1) == '+' || core.charAt(i + 1) == '-')) i++;
                    continue;
                }
                return false;
            }
            return seenDigit && (!seenExp || seenExpDigit);
        }

        /** Parses a TS numeric literal accepted by {@link #isNumberLit}. Floats keep their value (0.5 stays 0.5). */
        private double parseNumberLit(String v) {
            String core = v;
            boolean neg = false;
            if (!core.isEmpty() && (core.charAt(0) == '+' || core.charAt(0) == '-')) {
                neg = core.charAt(0) == '-';
                core = core.substring(1);
            }
            if (core.endsWith("n")) core = core.substring(0, core.length() - 1);
            String lower = core.toLowerCase();
            double value;
            if (lower.startsWith("0x")) value = new BigInteger(lower.substring(2), 16).doubleValue();
            else if (lower.startsWith("0o")) value = new BigInteger(lower.substring(2), 8).doubleValue();
            else if (lower.startsWith("0b")) value = new BigInteger(lower.substring(2), 2).doubleValue();
            else value = Double.parseDouble(core);
            return neg ? -value : value;
        }

        /** Output form of enumeration numeric values: integer values do not include a decimal point (0, not 0.0), non-integers retain double literals. */
        private static String formatEnumNumber(double v) {
            if (v == Math.rint(v) && Math.abs(v) <= 9.007199254740992E15) {
                return String.valueOf((long) v);
            }
            return String.valueOf(v);
        }

        /// After {@link #isNumberLit} fails, distinguish a malformed token such as `1e+`
        /// from a computed expression such as `1 + 2`.
        private boolean looksLikeNumberLiteral(String v) {
            if (v.isEmpty()) return false;
            return v.matches("[+-]?(?:(?:0[xX][0-9a-zA-Z]*)|(?:0[oO][0-9a-zA-Z]*)|(?:0[bB][0-9a-zA-Z]*)|(?:\\d+(?:\\.\\d*)?|\\.\\d+)(?:[eE][+-]?\\d*)?)n?");
        }

        /// @param valueStart authored offset of the member value, or `-1` if unknown
        private NekoCompileException badEnumNumberLiteral(String literal, int valueStart) {
            return diagnostic("Invalid TypeScript enum numeric literal '" + literal + "' in " + file, valueStart);
        }

        private void transformNamespaces() {
            if (out.indexOf("namespace") >= 0 || out.indexOf("module") >= 0) transformDeclarations(false);
        }

        private int transformOneNamespace(int start, Set<String> bindings) {
            int kwLen = NekoSourceLexerBase.startsWithKeyword(out, out.length(), start, "namespace") ? 9 : 6;
            int nameStart = NekoSourceLexerBase.skipCommentOrWhitespace(out, out.length(), start + kwLen);
            int end = NekoSourceLexerBase.readIdentifierEnd(out, out.length(), nameStart);
            if (nameStart == end) return start + kwLen;
            String name = out.substring(nameStart, end);
            int braceOpen = NekoSourceLexerBase.skipCommentOrWhitespace(out, out.length(), end);
            int suffix = -1;
            if (braceOpen < out.length() && out.charAt(braceOpen) == '.') {
                suffix = braceOpen + 1;
                while (braceOpen < out.length() && out.charAt(braceOpen) == '.') {
                    int component = NekoSourceLexerBase.skipCommentOrWhitespace(out, out.length(), braceOpen + 1);
                    end = NekoSourceLexerBase.readIdentifierEnd(out, out.length(), component);
                    if (component == end) return start + kwLen;
                    braceOpen = NekoSourceLexerBase.skipCommentOrWhitespace(out, out.length(), end);
                }
            }
            if (braceOpen >= out.length() || out.charAt(braceOpen) != '{') return start + kwLen;
            int braceClose = matchingBrace(out, braceOpen);
            if (braceClose < 0) return out.length();
            String body = out.substring(braceOpen + 1, braceClose);
            if (suffix >= 0) body = "export namespace " + out.substring(suffix, braceOpen) + "{" + body + "}";
            boolean first = bindings.add(name);
            if (!first) {
                int previous = NekoSourceLexerBase.previousNonTrivia(out, out.length(), start - 1);
                if (NekoSourceLexerBase.startsWithKeyword(out, out.length(), previous - 5, "export")) {
                    eraseOutRange(previous - 5, previous + 1);
                }
            }
            String wrapped = generateNamespaceIife(name, body, first);
            rewrite(start, braceClose + 1, wrapped);
            return start;
        }

        private String generateNamespaceIife(String name, String body, boolean first) {
            List<String> nested = new ArrayList<>();
            Set<String> members = new LinkedHashSet<>();
            StringBuilder cleaned = new StringBuilder();
            int i = 0, n = body.length(), lastCopy = 0;
            LexTracker lex = new LexTracker();
            while (i < n) {
                char c = body.charAt(i);
                if (c == '\'' || c == '"') {
                    i = NekoSourceLexerBase.skipString(body, n, i, c);
                    lex.onValue();
                    continue;
                }
                if (c == '`') {
                    i = NekoSourceLexerBase.skipTemplate(body, n, i);
                    lex.onValue();
                    continue;
                }
                if (c == '/') {
                    int skipped = NekoSourceLexerBase.skipSlash(body, n, i, lex.state);
                    lex.onSlash(body, n, i, skipped);
                    if (skipped != i) { i = skipped; continue; }
                    i++;
                    continue;
                }
                if (c == '=' && i + 1 < n && body.charAt(i + 1) == '>') {
                    lex.onArrow();
                    i += 2;
                    continue;
                }
                if (c == '{') {
                    lex.onOpenBrace();
                    i++;
                    continue;
                }
                if (c == '}') {
                    lex.onCloseBrace();
                    i++;
                    continue;
                }
                if (isIdentifierStart(c)) {
                    int end = NekoSourceLexerBase.readIdentifierEnd(body, n, i + 1);
                    if (lex.braceTop == 0 && NekoSourceLexerBase.startsWithKeyword(body, n, i, "export")) {
                        int after = NekoSourceLexerBase.skipCommentOrWhitespace(body, n, end);
                        if (NekoSourceLexerBase.startsWithKeyword(body, n, after, "async")) {
                            after = NekoSourceLexerBase.skipCommentOrWhitespace(body, n, after + 5);
                        }
                        int kwLen = declKwLen(body, after);
                        if (kwLen > 0) {
                            int ms = NekoSourceLexerBase.skipCommentOrWhitespace(body, n, after + kwLen);
                            if (ms < n && body.charAt(ms) == '*') ms = NekoSourceLexerBase.skipCommentOrWhitespace(body, n, ms + 1);
                            int me = NekoSourceLexerBase.readIdentifierEnd(body, n, ms);
                            String member = body.substring(ms, me);
                            if (!member.isEmpty() && members.add(member) && (kwLen == 9 || kwLen == 6)) {
                                nested.add(member);
                            }
                            cleaned.append(body, lastCopy, i).append("      "); // 6 spaces to erase 'export'
                            lastCopy = end;
                            i = end;
                            lex.reset(NekoSourceLexerBase.STATE_REGEX_ALLOWED);
                            continue;
                        } else if (kwLen == -1) {
                            // Type-only exports have no runtime binding.
                            cleaned.append(body, lastCopy, i).append("      ");
                            lastCopy = end;
                            i = end;
                            lex.reset(NekoSourceLexerBase.STATE_REGEX_ALLOWED);
                            continue;
                        }
                    }
                    lex.onIdentifier(body, i, end);
                    i = end;
                    continue;
                }
                if (c >= '0' && c <= '9') {
                    i = skipNumberLiteral(body, n, i, lex.state != NekoSourceLexerBase.STATE_AFTER_DOT);
                    lex.onValue();
                    continue;
                }
                if (NekoSourceLexerBase.isUpdateOperator(body, n, i)) {
                    lex.onUpdateOperator();
                    i += 2;
                    continue;
                }
                if (NekoSourceLexerBase.isSpreadOperator(body, n, i)) {
                    lex.onSpreadOperator();
                    i += 3;
                    continue;
                }
                lex.onChar(body, n, i, c);
                i++;
            }
            cleaned.append(body, lastCopy, n);
            StringBuilder sb = new StringBuilder();
            if (first) sb.append("var ").append(name).append(";\n");
            sb.append("(function (").append(name).append(") {\n");
            for (String child : nested) sb.append("var ").append(child).append(" = ").append(name).append('.').append(child).append(";\n");
            sb.append(cleaned).append('\n');
            for (String m : members) sb.append(name).append('.').append(m).append(" = ").append(m).append(";\n");
            sb.append("})(").append(name).append(" || (").append(name).append(" = {}));");
            return sb.toString();
        }

        private int declKwLen(String body, int i) {
            int n = body.length();
            if (NekoSourceLexerBase.startsWithKeyword(body, n, i, "function")) return 8;
            if (NekoSourceLexerBase.startsWithKeyword(body, n, i, "const")) return 5;
            if (NekoSourceLexerBase.startsWithKeyword(body, n, i, "class")) return 5;
            if (NekoSourceLexerBase.startsWithKeyword(body, n, i, "namespace")) return 9;
            if (NekoSourceLexerBase.startsWithKeyword(body, n, i, "module")) return 6;
            if (NekoSourceLexerBase.startsWithKeyword(body, n, i, "let")) return 3;
            if (NekoSourceLexerBase.startsWithKeyword(body, n, i, "var")) return 3;
            if (NekoSourceLexerBase.startsWithKeyword(body, n, i, "interface")) return -1; // Sentinel: remove 'export' but do not treat as a value member
            if (NekoSourceLexerBase.startsWithKeyword(body, n, i, "type")) return -1;
            return 0;
        }

        // ---- Parameter properties constructor(public name) -> erase modifiers + insert this.name=name into constructor body ----
        private record ConstructorSite(int offset, boolean derived) {}

        private void transformParameterProperties() {
            List<ConstructorSite> sites = scanTopLevelConstructors();
            if (sites.isEmpty()) return;
            int shift = 0;
            int processedUntil = 0;
            for (ConstructorSite site : sites) {
                int start = site.offset() + shift;
                if (start < processedUntil) continue;
                int lenBefore = out.length();
                processedUntil = transformOneConstructor(start, site.derived());
                shift += out.length() - lenBefore;
            }
        }

        private int transformOneConstructor(int start, boolean derived) {
            int i = NekoSourceLexerBase.nextNonWhitespace(out, out.length(), start + 11); // Skip 'constructor'
            if (i >= out.length() || out.charAt(i) != '(') return start + 11;
            int parenClose = matchingParen(out, i);
            if (parenClose < 0) return start + 11;
            String params = out.substring(i + 1, parenClose);
            List<String> assigned = new ArrayList<>();
            String cleanedParams = cleanParamProperties(params, assigned);
            if (assigned.isEmpty()) return parenClose + 1; // No parameter properties, skip
            int j = parenClose + 1;
            int braceOpen = -1;
            while (j < out.length()) {
                char c = out.charAt(j);
                if (c == '\'' || c == '"') { j = NekoSourceLexerBase.skipString(out, out.length(), j, c); continue; }
                if (c == '`') { j = NekoSourceLexerBase.skipTemplate(out, out.length(), j); continue; }
                if (c == '/' && j + 1 < out.length() && out.charAt(j + 1) == '/') { j = NekoSourceLexerBase.skipLineComment(out, out.length(), j + 2); continue; }
                if (c == '/' && j + 1 < out.length() && out.charAt(j + 1) == '*') { j = NekoSourceLexerBase.skipBlockComment(out, out.length(), j + 2); continue; }
                if (c == '{') { braceOpen = j; break; }
                if (c == ';') return j + 1; // Declaration without body
                j++;
            }
            if (braceOpen < 0) return parenClose + 1;

            int insertionPoint = braceOpen + 1;
            if (derived) {
                int superCallEnd = findTopLevelSuperCallEnd(braceOpen);
                if (superCallEnd < 0) {
                    throw diagnostic("Cannot transform derived constructor parameter properties in "
                        + file + ": constructor has no legal top-level super(...) call.", braceOpen);
                }
                insertionPoint = superCallEnd;
            }

            rewrite(i + 1, parenClose, cleanedParams); // Erase parameter modifiers
            int delta = cleanedParams.length() - (parenClose - i - 1);
            insertionPoint += delta; // Parameter replacement occurs before the constructor body and insertion point
            StringBuilder assigns = new StringBuilder();
            if (derived) assigns.append(';');
            for (String name : assigned) assigns.append(" this.").append(name).append(" = ").append(name).append(";");
            rewrite(insertionPoint, insertionPoint, assigns.toString());
            return insertionPoint + assigns.length();
        }

        /// Scans `out` once in linear time to find every top-level `constructor` directly inside a
        /// class body, recording whether the enclosing class header contains a top-level `extends`.
        private List<ConstructorSite> scanTopLevelConstructors() {
            List<ConstructorSite> sites = new ArrayList<>();
            int outLen = out.length();
            boolean[] braceIsClass = new boolean[16];
            boolean[] braceIsDerived = new boolean[16];
            int braceTop = 0;
            Map<Integer, Boolean> pendingClassDerivedByOpen = new HashMap<>();
            LexTracker lex = new LexTracker();
            int i = 0;
            while (i < outLen) {
                char c = out.charAt(i);
                if (c == '\'' || c == '"') {
                    i = NekoSourceLexerBase.skipString(out, outLen, i, c);
                    lex.onValue();
                    continue;
                }
                if (c == '`') {
                    i = NekoSourceLexerBase.skipTemplate(out, outLen, i);
                    lex.onValue();
                    continue;
                }
                if (c == '/') {
                    int skipped = NekoSourceLexerBase.skipSlash(out, outLen, i, lex.state);
                    lex.onSlash(out, outLen, i, skipped);
                    if (skipped != i) { i = skipped; continue; }
                    i++;
                    continue;
                }
                if (c == '=' && i + 1 < outLen && out.charAt(i + 1) == '>') {
                    lex.onArrow();
                    i += 2;
                    continue;
                }
                if (c == '{') {
                    if (braceTop == braceIsClass.length) {
                        boolean[] nextClass = new boolean[braceIsClass.length * 2];
                        boolean[] nextDerived = new boolean[braceIsDerived.length * 2];
                        System.arraycopy(braceIsClass, 0, nextClass, 0, braceTop);
                        System.arraycopy(braceIsDerived, 0, nextDerived, 0, braceTop);
                        braceIsClass = nextClass;
                        braceIsDerived = nextDerived;
                    }
                    Boolean derived = pendingClassDerivedByOpen.remove(i);
                    braceIsClass[braceTop] = derived != null;
                    braceIsDerived[braceTop] = Boolean.TRUE.equals(derived);
                    braceTop++;
                    lex.onOpenBrace();
                    i++;
                    continue;
                }
                if (c == '}') {
                    if (braceTop > 0) braceTop--;
                    lex.onCloseBrace();
                    i++;
                    continue;
                }
                if (isIdentifierStart(c)) {
                    int end = NekoSourceLexerBase.readIdentifierEnd(out, outLen, i + 1);
                    int wordLen = end - i;
                    if (lex.state != NekoSourceLexerBase.STATE_AFTER_DOT) {
                        if (wordLen == 5 && NekoSourceLexerBase.startsWithKeyword(out, outLen, i, "class")) {
                            int bodyOpen = findClassBodyOpen(end);
                            if (bodyOpen >= 0) {
                                pendingClassDerivedByOpen.put(bodyOpen, classHeaderHasExtends(end, bodyOpen));
                            }
                        } else if (wordLen == 11
                                && braceTop > 0
                                && braceIsClass[braceTop - 1]
                                && NekoSourceLexerBase.startsWithKeyword(out, outLen, i, "constructor")) {
                            sites.add(new ConstructorSite(i, braceIsDerived[braceTop - 1]));
                        }
                    }
                    lex.onIdentifier(out, i, end);
                    i = end;
                    continue;
                }
                if (c >= '0' && c <= '9') {
                    i = skipNumberLiteral(out, outLen, i, lex.state != NekoSourceLexerBase.STATE_AFTER_DOT);
                    lex.onValue();
                    continue;
                }
                if (NekoSourceLexerBase.isUpdateOperator(out, outLen, i)) {
                    lex.onUpdateOperator();
                    i += 2;
                    continue;
                }
                if (NekoSourceLexerBase.isSpreadOperator(out, outLen, i)) {
                    lex.onSpreadOperator();
                    i += 3;
                    continue;
                }
                lex.onChar(out, outLen, i, c);
                i++;
            }
            return sites;
        }

        private int findClassBodyOpen(int from) {
            int outLen = out.length();
            int i = NekoSourceLexerBase.skipCommentOrWhitespace(out, outLen, from);
            if (i < outLen && out.charAt(i) == '{') return i;
            if (i >= outLen || !isIdentifierStart(out.charAt(i))) return -1;

            int paren = 0;
            int bracket = 0;
            int braceDepth = 0;
            int nestedClasses = 0;
            LexTracker lex = new LexTracker();
            while (i < outLen) {
                char c = out.charAt(i);
                if (c == '\'' || c == '"') {
                    i = NekoSourceLexerBase.skipString(out, outLen, i, c);
                    lex.onValue();
                    continue;
                }
                if (c == '`') {
                    i = NekoSourceLexerBase.skipTemplate(out, outLen, i);
                    lex.onValue();
                    continue;
                }
                if (c == '/') {
                    int skipped = NekoSourceLexerBase.skipSlash(out, outLen, i, lex.state);
                    lex.onSlash(out, outLen, i, skipped);
                    if (skipped != i) { i = skipped; continue; }
                    i++;
                    continue;
                }
                if (c == '=' && i + 1 < outLen && out.charAt(i + 1) == '>') {
                    lex.onArrow();
                    i += 2;
                    continue;
                }
                if (braceDepth > 0) {
                    if (c == '{') {
                        braceDepth++;
                        lex.onOpenBrace();
                        i++;
                        continue;
                    }
                    if (c == '}') {
                        braceDepth--;
                        lex.onCloseBrace();
                        i++;
                        continue;
                    }
                } else {
                    if (c == '(') {
                        paren++;
                        lex.onChar(out, outLen, i, c);
                        i++;
                        continue;
                    }
                    if (c == ')' && paren > 0) {
                        paren--;
                        lex.onChar(out, outLen, i, c);
                        i++;
                        continue;
                    }
                    if (c == '[') {
                        bracket++;
                        lex.onChar(out, outLen, i, c);
                        i++;
                        continue;
                    }
                    if (c == ']' && bracket > 0) {
                        bracket--;
                        lex.onChar(out, outLen, i, c);
                        i++;
                        continue;
                    }
                    if (c == '{') {
                        if (paren == 0 && bracket == 0) {
                            if (nestedClasses == 0) return i;
                            nestedClasses--;
                            braceDepth = 1;
                        }
                        lex.onOpenBrace();
                        i++;
                        continue;
                    }
                    if (c == '}') {
                        if (paren == 0 && bracket == 0) return -1;
                        lex.onCloseBrace();
                        i++;
                        continue;
                    }
                    if ((c == ';' || c == ':') && paren == 0 && bracket == 0) {
                        return -1;
                    }
                }
                if (isIdentifierStart(c)) {
                    int end = NekoSourceLexerBase.readIdentifierEnd(out, outLen, i + 1);
                    if (braceDepth == 0 && paren == 0 && bracket == 0
                            && lex.state != NekoSourceLexerBase.STATE_AFTER_DOT
                            && end - i == 5
                            && NekoSourceLexerBase.startsWithKeyword(out, outLen, i, "class")) {
                        nestedClasses++;
                    }
                    lex.onIdentifier(out, i, end);
                    i = end;
                    continue;
                }
                if (c >= '0' && c <= '9') {
                    i = skipNumberLiteral(out, outLen, i, lex.state != NekoSourceLexerBase.STATE_AFTER_DOT);
                    lex.onValue();
                    continue;
                }
                if (NekoSourceLexerBase.isUpdateOperator(out, outLen, i)) {
                    lex.onUpdateOperator();
                    i += 2;
                    continue;
                }
                if (NekoSourceLexerBase.isSpreadOperator(out, outLen, i)) {
                    lex.onSpreadOperator();
                    i += 3;
                    continue;
                }
                lex.onChar(out, outLen, i, c);
                i++;
            }
            return -1;
        }

        private boolean classHeaderHasExtends(int from, int bodyOpen) {
            int paren = 0;
            int bracket = 0;
            int brace = 0;
            int i = from;
            LexTracker lex = new LexTracker();
            while (i < bodyOpen) {
                char c = out.charAt(i);
                if (c == '\'' || c == '"') {
                    i = NekoSourceLexerBase.skipString(out, bodyOpen, i, c);
                    lex.onValue();
                    continue;
                }
                if (c == '`') {
                    i = NekoSourceLexerBase.skipTemplate(out, bodyOpen, i);
                    lex.onValue();
                    continue;
                }
                if (c == '/') {
                    int skipped = NekoSourceLexerBase.skipSlash(out, bodyOpen, i, lex.state);
                    lex.onSlash(out, bodyOpen, i, skipped);
                    if (skipped != i) { i = skipped; continue; }
                    i++;
                    continue;
                }
                if (c == '=' && i + 1 < bodyOpen && out.charAt(i + 1) == '>') {
                    lex.onArrow();
                    i += 2;
                    continue;
                }
                if (c == '{') { brace++; lex.onOpenBrace(); i++; continue; }
                if (c == '}') { if (brace > 0) brace--; lex.onCloseBrace(); i++; continue; }
                if (c == '(') { paren++; lex.onChar(out, bodyOpen, i, c); i++; continue; }
                if (c == ')' && paren > 0) { paren--; lex.onChar(out, bodyOpen, i, c); i++; continue; }
                if (c == '[') { bracket++; lex.onChar(out, bodyOpen, i, c); i++; continue; }
                if (c == ']' && bracket > 0) { bracket--; lex.onChar(out, bodyOpen, i, c); i++; continue; }
                if (isIdentifierStart(c)) {
                    int end = NekoSourceLexerBase.readIdentifierEnd(out, bodyOpen, i + 1);
                    if (brace == 0 && paren == 0 && bracket == 0
                            && lex.state != NekoSourceLexerBase.STATE_AFTER_DOT
                            && end - i == 7
                            && NekoSourceLexerBase.startsWithKeyword(out, bodyOpen, i, "extends")) {
                        return true;
                    }
                    lex.onIdentifier(out, i, end);
                    i = end;
                    continue;
                }
                if (c >= '0' && c <= '9') {
                    i = skipNumberLiteral(out, bodyOpen, i, lex.state != NekoSourceLexerBase.STATE_AFTER_DOT);
                    lex.onValue();
                    continue;
                }
                if (NekoSourceLexerBase.isUpdateOperator(out, bodyOpen, i)) {
                    lex.onUpdateOperator();
                    i += 2;
                    continue;
                }
                if (NekoSourceLexerBase.isSpreadOperator(out, bodyOpen, i)) {
                    lex.onSpreadOperator();
                    i += 3;
                    continue;
                }
                lex.onChar(out, bodyOpen, i, c);
                i++;
            }
            return false;
        }

        /// Return the position after the semicolon of a legal, independent top-level `super(...);` statement.
        private int findTopLevelSuperCallEnd(int bodyOpen) {
            int bodyClose = matchingBrace(out, bodyOpen);
            if (bodyClose < 0) return -1;
            int brace = 0, paren = 0, bracket = 0, i = bodyOpen + 1;
            LexTracker lex = new LexTracker();
            int len = out.length();
            while (i < bodyClose) {
                char c = out.charAt(i);
                if (c == '\'' || c == '"') {
                    i = NekoSourceLexerBase.skipString(out, len, i, c);
                    lex.onValue();
                    continue;
                }
                if (c == '`') {
                    i = NekoSourceLexerBase.skipTemplate(out, len, i);
                    lex.onValue();
                    continue;
                }
                if (c == '/') {
                    int skipped = NekoSourceLexerBase.skipSlash(out, len, i, lex.state);
                    lex.onSlash(out, len, i, skipped);
                    if (skipped != i) { i = skipped; continue; }
                    i++;
                    continue;
                }
                if (c == '=' && i + 1 < bodyClose && out.charAt(i + 1) == '>') {
                    lex.onArrow();
                    i += 2;
                    continue;
                }
                if (c == '{') { brace++; lex.onOpenBrace(); i++; continue; }
                if (c == '}') { if (brace > 0) brace--; lex.onCloseBrace(); i++; continue; }
                if (c == '(') { paren++; lex.onChar(out, bodyClose, i, c); i++; continue; }
                if (c == ')') { if (paren > 0) paren--; lex.onChar(out, bodyClose, i, c); i++; continue; }
                if (c == '[') { bracket++; lex.onChar(out, bodyClose, i, c); i++; continue; }
                if (c == ']') { if (bracket > 0) bracket--; lex.onChar(out, bodyClose, i, c); i++; continue; }
                if (isIdentifierStart(c)) {
                    int end = NekoSourceLexerBase.readIdentifierEnd(out, bodyClose, i + 1);
                    if (brace == 0 && paren == 0 && bracket == 0
                            && lex.state != NekoSourceLexerBase.STATE_AFTER_DOT
                            && end - i == 5
                            && NekoSourceLexerBase.startsWithKeyword(out, len, i, "super")
                            && standaloneStatementStart(i, bodyOpen)) {
                        int callOpen = NekoSourceLexerBase.skipCommentOrWhitespace(out, len, end);
                        if (callOpen < bodyClose && out.charAt(callOpen) == '(') {
                            int callClose = matchingParen(out, callOpen);
                            if (callClose >= 0 && callClose < bodyClose) {
                                int statementEnd = NekoSourceLexerBase.skipCommentOrWhitespace(out, len, callClose + 1);
                                if (statementEnd < bodyClose && out.charAt(statementEnd) == ';') return statementEnd + 1;
                                if (statementEnd == bodyClose) return callClose + 1;
                                if (hasOutLineTerminator(callClose + 1, statementEnd)
                                    && !continuesSuperCallExpression(statementEnd)) return callClose + 1;
                            }
                        }
                    }
                    lex.onIdentifier(out, i, end);
                    i = end;
                    continue;
                }
                if (c >= '0' && c <= '9') {
                    i = skipNumberLiteral(out, bodyClose, i, lex.state != NekoSourceLexerBase.STATE_AFTER_DOT);
                    lex.onValue();
                    continue;
                }
                if (NekoSourceLexerBase.isUpdateOperator(out, bodyClose, i)) {
                    lex.onUpdateOperator();
                    i += 2;
                    continue;
                }
                if (NekoSourceLexerBase.isSpreadOperator(out, bodyClose, i)) {
                    lex.onSpreadOperator();
                    i += 3;
                    continue;
                }
                lex.onChar(out, bodyClose, i, c);
                i++;
            }
            return -1;
        }

        private boolean standaloneStatementStart(int keywordStart, int bodyOpen) {
            int previous = NekoSourceLexerBase.previousNonTrivia(out, out.length(), keywordStart - 1);
            boolean crossedLine = hasOutLineTerminator(previous + 1, keywordStart);
            if (previous <= bodyOpen || out.charAt(previous) == ';' || out.charAt(previous) == '}') return true;
            return crossedLine && ".?=,+-*/%&|!<>([{".indexOf(out.charAt(previous)) < 0;
        }

        private boolean hasOutLineTerminator(int from, int to) {
            for (int i = from; i < to; i++) {
                char c = out.charAt(i);
                if (c == '\n' || c == '\r') return true;
            }
            return false;
        }

        private boolean continuesSuperCallExpression(int tokenStart) {
            char c = out.charAt(tokenStart);
            return c == '.' || c == '?' || c == '[' || c == '(' || c == '`';
        }

        private String cleanParamProperties(String params, List<String> assigned) {
            StringBuilder cleaned = new StringBuilder();
            int i = 0, n = params.length(), segStart = 0;
            while (i < n) {
                char c = params.charAt(i);
                if (c == '\'' || c == '"') { i = NekoSourceLexerBase.skipString(params, n, i, c); continue; }
                if (c == '(' || c == '[' || c == '{') { i = skipPair(params, i); continue; }
                if (c == ',') {
                    if (segStart < i) processParam(params.substring(segStart, i), cleaned, assigned);
                    cleaned.append(',');
                    segStart = i + 1;
                }
                i++;
            }
            if (segStart < n) processParam(params.substring(segStart, n), cleaned, assigned);
            return cleaned.toString();
        }

        private void processParam(String seg, StringBuilder cleaned, List<String> assigned) {
            int i = 0, n = seg.length();
            int firstNonMod = -1;
            String paramName = null;
            boolean parameterProperty = false;
            while (i < n) {
                i = NekoSourceLexerBase.skipCommentOrWhitespace(seg, n, i);
                if (i >= n || !isIdentifierStart(seg.charAt(i))) break;
                int ws = i;
                i = NekoSourceLexerBase.readIdentifierEnd(seg, n, i);
                String word = seg.substring(ws, i);
                int next = NekoSourceLexerBase.skipCommentOrWhitespace(seg, n, i);
                if (isClassMemberModifier(word) && !word.equals("abstract")
                        && next < n && isIdentifierStart(seg.charAt(next))) {
                    parameterProperty = true;
                    continue;
                }
                firstNonMod = ws;
                paramName = word;
                break;
            }
            if (firstNonMod >= 0 && paramName != null && parameterProperty) {
                assigned.add(paramName);
                cleaned.append(seg, firstNonMod, n);
            } else {
                cleaned.append(seg);
            }
        }

        private int skipPair(String s, int open) {
            char oc = s.charAt(open);
            char cc = oc == '(' ? ')' : (oc == '[' ? ']' : '}');
            int depth = 0, i = open, n = s.length();
            while (i < n) {
                char c = s.charAt(i);
                if (c == '\'' || c == '"') { i = NekoSourceLexerBase.skipString(s, n, i, c); continue; }
                if (c == oc) depth++;
                else if (c == cc) { depth--; if (depth == 0) return i + 1; }
                i++;
            }
            return n;
        }

        private static int matchingBrace(CharSequence text, int open) {
            return matchingDelimiter(text, open, '{', '}');
        }

        private static int matchingParen(CharSequence text, int open) {
            return matchingDelimiter(text, open, '(', ')');
        }

        private static int matchingDelimiter(CharSequence text, int open, char openChar, char closeChar) {
            int depth = 0;
            int n = text.length();
            int i = open;
            LexTracker lex = new LexTracker();
            while (i < n) {
                char c = text.charAt(i);
                if (c == '\'' || c == '"') {
                    i = NekoSourceLexerBase.skipString(text, n, i, c);
                    lex.onValue();
                    continue;
                }
                if (c == '`') {
                    i = NekoSourceLexerBase.skipTemplate(text, n, i);
                    lex.onValue();
                    continue;
                }
                if (c == '/') {
                    int skipped = NekoSourceLexerBase.skipSlash(text, n, i, lex.state);
                    lex.onSlash(text, n, i, skipped);
                    if (skipped != i) { i = skipped; continue; }
                    i++;
                    continue;
                }
                if (c == '=' && i + 1 < n && text.charAt(i + 1) == '>') {
                    lex.onArrow();
                    i += 2;
                    continue;
                }
                if (c == openChar) {
                    depth++;
                    if (c == '{') lex.onOpenBrace();
                    else lex.onChar(text, n, i, c);
                    i++;
                    continue;
                }
                if (c == closeChar) {
                    if (--depth == 0) return i;
                    if (c == '}') lex.onCloseBrace();
                    else lex.onChar(text, n, i, c);
                    i++;
                    continue;
                }
                if (c == '{') {
                    lex.onOpenBrace();
                    i++;
                    continue;
                }
                if (c == '}') {
                    lex.onCloseBrace();
                    i++;
                    continue;
                }
                if (NekoSourceLexerBase.isIdentifierStart(c)) {
                    int end = NekoSourceLexerBase.readIdentifierEnd(text, n, i + 1);
                    lex.onIdentifier(text, i, end);
                    i = end;
                    continue;
                }
                if (c >= '0' && c <= '9') {
                    i = skipNumberLiteral(text, n, i, lex.state != NekoSourceLexerBase.STATE_AFTER_DOT);
                    lex.onValue();
                    continue;
                }
                if (NekoSourceLexerBase.isUpdateOperator(text, n, i)) {
                    lex.onUpdateOperator();
                    i += 2;
                    continue;
                }
                if (NekoSourceLexerBase.isSpreadOperator(text, n, i)) {
                    lex.onSpreadOperator();
                    i += 3;
                    continue;
                }
                lex.onChar(text, n, i, c);
                i++;
            }
            return -1;
        }

        /** Whether 'type'/'interface' is followed by an identifier (declaration name), to distinguish between type alias and property/variable name 'type'. */
        private boolean typeDeclAfter(int afterKw) {
            int p = nextNonWhitespace(afterKw);
            return p < length && isIdentifierStart(source.charAt(p));
        }

        private int eraseTypeDeclaration(int start) {
            int end = statementOrBlockDeclarationEnd(start);
            eraseRange(start, end);
            return end;
        }

        private int eraseDeclare(int start) {
            int after = nextNonWhitespace(start + "declare".length());
            if (startsWithKeyword(after, "global") || startsWithKeyword(after, "module") || startsWithKeyword(after, "namespace")
                    || startsWithKeyword(after, "const") || startsWithKeyword(after, "let") || startsWithKeyword(after, "var")
                    || startsWithKeyword(after, "class") || startsWithKeyword(after, "abstract") || startsWithKeyword(after, "function")
                    || startsWithKeyword(after, "enum")) {
                // Removing only `declare` would leave an uninitialized `const`.
                int end = statementOrBlockDeclarationEnd(start);
                eraseRange(start, end);
                return end;
            }
            eraseRange(start, after);
            return after;
        }

        private int eraseModuleStatement(int start) {
            int end = statementEnd(start);
            int next = skipTrivia(end);
            if (end > start && source.charAt(end - 1) != ';' && startsWithKeyword(next, "from")) {
                int module = skipTrivia(next + 4);
                if (moduleStringAt(module)) end = statementEnd(module);
            }
            eraseRange(start, end);
            return end;
        }

        private boolean moduleStringAt(int i) {
            return i < length && (source.charAt(i) == '\'' || source.charAt(i) == '"');
        }

        private int skipTrivia(int i) {
            return NekoSourceLexerBase.skipCommentOrWhitespace(source, length, i);
        }

        /// Unlike {@link #eraseModuleStatement}, stop at the end of an exported interface body
        /// so a following statement on the same line survives.
        private int eraseExportTypeDeclaration(int start) {
            int typeStart = nextNonWhitespace(start + "export".length());
            int typeEnd = readIdentifierEnd(typeStart);
            int clauseStart = nextNonWhitespace(typeEnd);
            if (startsWithKeyword(typeStart, "type") && clauseStart < length
                    && (source.charAt(clauseStart) == '{' || source.charAt(clauseStart) == '*')) {
                return eraseModuleStatement(start);
            }
            int end = statementOrBlockDeclarationEnd(start);
            eraseRange(start, end);
            return end;
        }

        private int eraseImplements(int start, int wordEnd) {
            int end = wordEnd;
            while (end < length) {
                char c = source.charAt(end);
                if (c == '\'' || c == '"') {
                    end = skipString(end, c);
                    continue;
                }
                if (c == '`') {
                    end = skipTemplate(end);
                    continue;
                }
                if (c == '{') break;
                end++;
            }
            eraseRange(start, end);
            return end;
        }

        private int eraseAssertion(int start, int wordEnd) {
            if (!assertionContext(start)) {
                return wordEnd;
            }
            int end = typeExpressionEnd(wordEnd, true);
            eraseRange(start, end);
            return end;
        }

        private boolean assertionContext(int start) {
            if (aliasClause[start]) {
                // 'as' in import/export value alias clause (import { A as B }): native JS alias, keep as is.
                return false;
            }
            int previous = previousNonWhitespace(start - 1);
            if (previous < 0) return false;
            char c = source.charAt(previous);
            return isIdentifierPart(c) || ")]}'\"`".indexOf(c) >= 0 || (c == '!' && nonNullAssertionAt(previous));
        }

        private boolean typeExportAfter(int index) {
            int i = nextNonWhitespace(index);
            return startsWithKeyword(i, "type") || startsWithKeyword(i, "interface");
        }

        private int namedClauseBrace(int afterKeyword) {
            int i = skipTrivia(afterKeyword);
            if (i < length && isIdentifierStart(source.charAt(i))) {
                i = skipTrivia(readIdentifierEnd(i + 1));
                if (i >= length || source.charAt(i) != ',') return -1;
                i = skipTrivia(i + 1);
            }
            return i < length && source.charAt(i) == '{' ? i : -1;
        }

        /// Named clauses have comma-separated specifiers, not expressions. `type as t`
        /// aliases a value, while `type T as t` (or `type as as t`) is type-only.
        private boolean typeSpecifier(int start, int end) {
            if (!startsWithKeyword(start, "type")) return false;
            int name = skipTrivia(start + 4);
            if (name >= end) return false;
            if (!startsWithKeyword(name, "as")) return true;
            int alias = skipTrivia(name + 2);
            return alias >= end || (startsWithKeyword(alias, "as") && skipTrivia(alias + 2) < end);
        }

        private int eraseInlineTypeSpecifiers(int brace) {
            int from = brace + 1;
            while (from < length) {
                int start = skipTrivia(from);
                int end = start;
                while (end < length && source.charAt(end) != '}' && source.charAt(end) != ',') {
                    end = moduleStringAt(end) ? skipString(end, source.charAt(end)) : end + 1;
                    end = skipTrivia(end);
                }
                if (end >= length) return length;
                boolean last = source.charAt(end) == '}';
                if (typeSpecifier(start, end)) {
                    int eraseFrom = last && from > brace + 1 ? from - 1 : start;
                    eraseRange(eraseFrom, last ? end : end + 1);
                }
                if (last) return end + 1;
                from = end + 1;
            }
            return from;
        }

        /** Matches the pair of closing brackets starting from 'open' (skipping strings/templates), returns -1 if not found. */
        private int matchingCloseBracket(int open, char openCh, char closeCh) {
            int depth = 0, i = open;
            while (i < length) {
                char c = source.charAt(i);
                if (c == '\'' || c == '"') { i = skipString(i, c); continue; }
                if (c == '`') { i = skipTemplate(i); continue; }
                if (c == openCh) depth++;
                else if (c == closeCh) { depth--; if (depth == 0) return i; }
                i++;
            }
            return -1;
        }

        private boolean genericTypeArgumentsAt(int start) {
            int previous = previousNonWhitespace(start - 1);
            if (previous < 0) return false;
            char previousChar = source.charAt(previous);
            // Use the surrounding tokens to distinguish type arguments and generic arrows
            // from comparisons. A matching angle pair alone is ambiguous.
            boolean arrowContext = previousChar == '=' || previousChar == ','
                || previousChar == '(' || previousChar == '{' || previousChar == '[' || previousChar == '?'
                || previousChar == ';'
                || previousChar == '\n' || previousChar == '\r' || previousChar == ':';
            if (!isIdentifierPart(previousChar) && previousChar != ')' && previousChar != ']' && previousChar != '.' && !arrowContext) {
                return false;
            }
            // A generic arrow can also follow an expression-introducing keyword.
            if (isIdentifierPart(previousChar)) {
                int ws = previous;
                while (ws > 0 && isIdentifierPart(source.charAt(ws - 1))) ws--;
                String word = source.substring(ws, previous + 1);
                if (word.equals("return") || word.equals("throw") || word.equals("yield")
                    || word.equals("await") || word.equals("default") || word.equals("case")) {
                    arrowContext = true;
                }
            }
            int close = matchingAngle(start);
            if (close < 0) return false;
            int next = nextNonWhitespace(close + 1);
            if (next >= length) return !arrowContext;
            char nextChar = source.charAt(next);
            if (startsWithKeyword(next, "extends") || startsWithKeyword(next, "implements")) {
                for (ClassBodyRange range : classBodies) {
                    if (range.headerStart() < start && start < range.open()) return true;
                }
            }
            if (nextChar == '(' || nextChar == '{') return true;
            if (nextChar == '=' && next + 1 < length && source.charAt(next + 1) == '>') return true;
            if ((isIdentifierPart(previousChar) || previousChar == ')' || previousChar == ']' || previousChar == '.') && nextChar == '(') {
                return true;
            }
            // A lowered TSX component can leave a standalone expression such as `Foo<number>`.
            if ((isIdentifierPart(previousChar) || previousChar == ')' || previousChar == ']' || previousChar == '.')
                && (nextChar == ',' || nextChar == ')' || nextChar == ']' || nextChar == ';'
                    || nextChar == '\n' || nextChar == '\r')) {
                return true;
            }
            return arrowContext && (nextChar == '(' || (nextChar == '=' && next + 1 < length && source.charAt(next + 1) == '>'));
        }

        private boolean typeAnnotationAt(int colon) {
            // Labels and `case` clauses can also end in an identifier or digit.
            if (caseOrLabelColon[colon]) return false;
            // Check ternaries before testing the token preceding the colon.
            if (isTernaryColon(colon)) return false;
            int previous = previousNonWhitespace(colon - 1);
            if (previous < 0) return false;
            char previousChar = source.charAt(previous);
            // Optional parameter name?: T -> `?` before `:`, an identifier before `?`
            if (previousChar == '?') {
                int beforeQ = previousNonWhitespace(previous - 1);
                return beforeQ >= 0 && isIdentifierPart(source.charAt(beforeQ)) && !objectLiteralPropertyColon(colon);
            }
            if (!isIdentifierPart(previousChar) && previousChar != ')' && previousChar != ']' && previousChar != '}') return false;
            // A `:` after `)` must be told apart: a function declaration parameter list (return type) vs. a method call/ternary
            if (previousChar == ')' && !parenIsReturnType(previous)) return false;
            int next = nextNonWhitespace(colon + 1);
            if (next >= length) return false;
            char nextChar = source.charAt(next);
            if (nextChar == ':' || nextChar == ',' || nextChar == ';' || nextChar == ')') return false;
            return !objectLiteralPropertyColon(colon);
        }

        private int thisParameterStart(int colon) {
            int end = previousNonWhitespace(colon - 1);
            if (end < 0 || !isIdentifierPart(source.charAt(end))) return -1;
            int start = end;
            while (start > 0 && isIdentifierPart(source.charAt(start - 1))) start--;
            if (!source.substring(start, end + 1).equals("this")) return -1;
            int before = previousNonWhitespace(start - 1);
            return before >= 0 && source.charAt(before) == '(' ? start : -1;
        }

        /** Whether `)` closes a function declaration parameter list (a valid return-type position); returns false for a method call or ternary. */
        private boolean parenIsReturnType(int closeParen) {
            int openParen = backwardMatchParen(closeParen);
            if (openParen < 0) return false;
            int before = previousNonWhitespace(openParen - 1);
            if (before < 0) return true;
            char bc = source.charAt(before);
            if (bc == '.') return false; // obj.method() call
            if (bc == '>' || bc == ')') return true; // <T>(params) or nested ))
            if (!isIdentifierPart(bc)) return true; // = ( , ; { [ + - etc. -> arrow/method
            int start = before;
            while (start > 0 && isIdentifierPart(source.charAt(start - 1))) start--;
            if (source.substring(start, before + 1).equals("function")) return true;
            int beforeName = previousNonWhitespace(start - 1);
            if (beforeName >= 0) {
                char bic = source.charAt(beforeName);
                if (bic == '.') return false; // a.b() call
                // Named calls in initializers and conditional branches cannot declare a return type.
                if (bic == '=' || bic == '?') return false;
                if (isIdentifierPart(bic)) {
                    int bs = beforeName;
                    while (bs > 0 && isIdentifierPart(source.charAt(bs - 1))) bs--;
                    String prev = source.substring(bs, beforeName + 1);
                    if (prev.equals("function")) return true;
                    if (prev.equals("if") || prev.equals("while") || prev.equals("for") || prev.equals("switch") || prev.equals("catch") || prev.equals("with") || prev.equals("return")) return false;
                }
                return true; // { ; , etc. -> method shorthand
            }
            return false;
        }

        /** Uses lexical pairs so literal and comment parentheses cannot change return-type detection. */
        private int backwardMatchParen(int closeParen) {
            return parenOpens.getOrDefault(closeParen, -1);
        }

        /** Whether the `:` sits in a ternary expression (a matching `?` at the same level in front, excluding `?:` optional parameters and `?.` optional chaining). */
        private boolean isTernaryColon(int colon) {
            int depth = 0;
            int i = colon - 1;
            while (i >= 0) {
                char c = source.charAt(i);
                if (c == ')' || c == ']' || c == '}') depth++;
                else if (c == '(' || c == '[' || c == '{') {
                    if (depth == 0) return false;
                    depth--;
                } else if (c == ';' || c == '\n' || c == '\r') return false;
                else if (depth == 0 && c == '?') {
                    int after = nextNonWhitespace(i + 1);
                    if (after < length && (source.charAt(after) == ':' || source.charAt(after) == '.')) { i--; continue; }
                    int before = previousNonWhitespace(i - 1);
                    if (before < 0) return false;
                    char bc = source.charAt(before);
                    if (bc == '.') return false;
                    if (isIdentifierPart(bc) || bc == ')' || bc == ']' || Character.isDigit(bc) || bc == '\'' || bc == '"') return true;
                    return false;
                }
                i--;
            }
            return false;
        }

        private boolean objectLiteralPropertyColon(int colon) {
            int previous = previousNonWhitespace(colon - 1);
            int next = nextNonWhitespace(colon + 1);
            if (previous < 0 || next >= length) return false;
            int beforeProperty = propertyStart(previous) - 1;
            int previousToken = previousNonWhitespace(beforeProperty);
            if (previousToken < 0) return false;
            char c = source.charAt(previousToken);
            if (c != '{' && c != ',') return false;
            int objectStart = enclosingOpenBrace(previousToken);
            if (objectStart < 0 || !objectLiteralContext(objectStart)) return false;
            // Inside `m(a: T, b: U)` the comma separates parameters, not properties.
            if (c == ',' && parenDepthBetween(objectStart + 1, previousToken) > 0) return false;
            return true;
        }

        /** Depth of unclosed `(` in the range [from, to); strings, templates and comments are skipped so
         *  parentheses inside literals do not interfere. */
        private int parenDepthBetween(int from, int to) {
            int depth = 0;
            int i = Math.max(0, from);
            int limit = Math.min(to, length);
            int lexState = NekoSourceLexerBase.STATE_REGEX_ALLOWED;
            while (i < limit) {
                char ch = source.charAt(i);
                if (ch == '\'' || ch == '"') {
                    i = skipString(i, ch);
                    lexState = NekoSourceLexerBase.STATE_AFTER_VALUE;
                    continue;
                }
                if (ch == '`') {
                    i = skipTemplate(i);
                    lexState = NekoSourceLexerBase.STATE_AFTER_VALUE;
                    continue;
                }
                if (ch == '/') {
                    int skipped = skipSlash(i, lexState);
                    lexState = NekoSourceLexerBase.stateAfterSlash(source, length, i, lexState, skipped);
                    if (skipped != i) {
                        i = skipped;
                        continue;
                    }
                    i++;
                    continue;
                }
                if (ch == '(') {
                    depth++;
                    lexState = NekoSourceLexerBase.STATE_REGEX_ALLOWED;
                    i++;
                    continue;
                }
                if (ch == ')') {
                    depth--;
                    lexState = NekoSourceLexerBase.STATE_AFTER_VALUE;
                    i++;
                    continue;
                }
                if (isIdentifierStart(ch)) {
                    int end = readIdentifierEnd(i + 1);
                    lexState = NekoSourceLexerBase.stateAfterIdentifier(source, i, end, lexState);
                    i = end;
                    continue;
                }
                if (ch >= '0' && ch <= '9') {
                    i = skipNumberLiteral(source, limit, i, lexState != NekoSourceLexerBase.STATE_AFTER_DOT);
                    lexState = NekoSourceLexerBase.STATE_AFTER_VALUE;
                    continue;
                }
                if (NekoSourceLexerBase.isUpdateOperator(source, limit, i)) {
                    lexState = NekoSourceLexerBase.STATE_AFTER_VALUE;
                    i += 2;
                    continue;
                }
                if (NekoSourceLexerBase.isSpreadOperator(source, limit, i)) {
                    lexState = NekoSourceLexerBase.STATE_REGEX_ALLOWED;
                    i += 3;
                    continue;
                }
                lexState = NekoSourceLexerBase.stateAfterChar(ch, lexState);
                i++;
            }
            return depth;
        }

        private int enclosingOpenBrace(int before) {
            int depth = 0;
            for (int i = before; i >= 0; i--) {
                char c = source.charAt(i);
                if (c == '}') {
                    depth++;
                } else if (c == '{') {
                    if (depth == 0) return i;
                    depth--;
                }
            }
            return -1;
        }

        private boolean objectLiteralContext(int openBrace) {
            int previous = previousNonWhitespace(openBrace - 1);
            if (previous < 0) return true;
            char c = source.charAt(previous);
            // When an identifier precedes the `{`: `{ }` after return/throw is an object literal; after else/do/try/finally or a function name it is a block
            if (isIdentifierPart(c)) {
                int end = previous + 1;
                int start = previous;
                while (start > 0 && isIdentifierPart(source.charAt(start - 1))) start--;
                String kw = source.substring(start, end);
                if (kw.equals("return") || kw.equals("throw")
                        || kw.equals("const") || kw.equals("let") || kw.equals("var")) return true;
                // key: { } -- an object literal after a property name (a `:` before the key), e.g. constants: { ... }
                int beforeKw = previousNonWhitespace(start - 1);
                return beforeKw >= 0 && source.charAt(beforeKw) == ':';
            }
            // A `{` after => opens an arrow function body block, not an object literal, e.g. (() => { function f(a: T) {} })
            if (c == '>' && previous - 1 >= 0 && source.charAt(previous - 1) == '=') return false;
            if (c == '>' && classBodyHeader(openBrace)) return false;
            return "=(:,[!&|?;{}<>+-*/%".indexOf(c) >= 0;
        }

        private boolean classBodyHeader(int bodyOpen) {
            int angle = 0;
            int paren = 0;
            int bracket = 0;
            for (int i = bodyOpen - 1; i >= 0; i--) {
                char c = source.charAt(i);
                if (c == '>') angle++;
                else if (c == '<' && angle > 0) angle--;
                else if (c == ')') paren++;
                else if (c == '(' && paren > 0) paren--;
                else if (c == ']') bracket++;
                else if (c == '[' && bracket > 0) bracket--;
                if (angle == 0 && paren == 0 && bracket == 0) {
                    if (c == ';' || c == '{' || c == '}') return false;
                    if (isIdentifierStart(c) && startsWithKeyword(i, "class")) return true;
                }
            }
            return false;
        }

        private int propertyStart(int endInclusive) {
            if (source.charAt(endInclusive) == ']') {
                return bracketOpens.getOrDefault(endInclusive, endInclusive);
            }
            int i = endInclusive;
            if (source.charAt(i) == '\'' || source.charAt(i) == '"') {
                char quote = source.charAt(i);
                i--;
                while (i >= 0) {
                    if (source.charAt(i) == quote) return i;
                    i--;
                }
                return endInclusive;
            }
            while (i >= 0 && isIdentifierPart(source.charAt(i))) i--;
            return i + 1;
        }

        private int typeAnnotationEnd(int start) {
            return typeExpressionEnd(start);
        }

        private int typeExpressionEnd(int start) {
            return typeExpressionEnd(start, false);
        }

        private int typeExpressionEnd(int start, boolean assertion) {
            int first = skipTrivia(start);
            int i = first;
            int angle = 0;
            int paren = 0;
            int bracket = 0;
            int brace = 0;
            int conditionalQuestions = 0;
            boolean conditionalType = false;
            while (i < length) {
                char c = source.charAt(i);
                boolean closedTypeParen = false;
                if (c == '\'' || c == '"') {
                    i = skipString(i, c);
                    continue;
                }
                if (c == '`') {
                    i = skipTemplate(i);
                    continue;
                }
                if (c == '/' && i + 1 < length) {
                    if (source.charAt(i + 1) == '/') { i = NekoSourceLexerBase.skipLineComment(source, length, i + 2); continue; }
                    if (source.charAt(i + 1) == '*') { i = NekoSourceLexerBase.skipBlockComment(source, length, i + 2); continue; }
                }
                if (assertion && angle == 0 && paren == 0 && bracket == 0 && brace == 0
                        && assertionBoundary(i, first, conditionalType)) return i;
                if (c == '<') angle++;
                else if (c == '>' && angle > 0 && source.charAt(i - 1) != '=') angle--;
                else if (c == '(') paren++;
                else if (c == ')' && paren > 0) {
                    paren--;
                    closedTypeParen = paren == 0;
                }
                else if (c == '[') bracket++;
                else if (c == ']' && bracket > 0) bracket--;
                else if (c == '{') {
                    if (angle == 0 && paren == 0 && bracket == 0 && brace == 0
                            && !typeObjectBraceAt(i, start, conditionalType)) return i;
                    brace++;
                } else if (c == '}' && brace > 0) {
                    brace--;
                    i++;
                    continue;
                }
                if (angle == 0 && paren == 0 && bracket == 0 && brace == 0) {
                    if (startsWithKeyword(i, "extends")) conditionalType = true;
                    if (c == ')' && closedTypeParen) {
                        int afterClose = NekoSourceLexerBase.skipCommentOrWhitespace(source, length, i + 1);
                        if (afterClose + 1 < length && source.charAt(afterClose) == '=' && source.charAt(afterClose + 1) == '>') {
                            i = afterClose + 2;
                            continue;
                        }
                        if (afterClose < length && ("|&[.?".indexOf(source.charAt(afterClose)) >= 0
                                || startsWithKeyword(afterClose, "extends"))) {
                            i++;
                            continue;
                        }
                    }
                    if (conditionalType && c == '?' && !(i + 1 < length && (source.charAt(i + 1) == '.' || source.charAt(i + 1) == '?'))) {
                        conditionalQuestions++;
                        i++;
                        continue;
                    }
                    if (conditionalType && c == ':' && conditionalQuestions > 0) {
                        conditionalQuestions--;
                        i++;
                        continue;
                    }
                    // An unmatched top-level colon may belong to a ternary, as in `x as T : y`.
                    if (c == '=' || c == ',' || c == ';' || c == ')' || c == '}' || c == ':' || c == '\n' || c == '\r') {
                        return i;
                    }
                }
                i++;
            }
            return i;
        }

        private boolean assertionBoundary(int i, int first, boolean conditionalType) {
            char c = source.charAt(i);
            return switch (c) {
                case '+', '*', '/', '%', '^', '!', ']', '>' -> true;
                case '&', '|' -> i + 1 < length && source.charAt(i + 1) == c;
                case '?' -> !conditionalType || source.startsWith("??", i) || source.startsWith("?.", i);
                case '-' -> {
                    int previous = previousNonWhitespace(i - 1);
                    yield i > first && "|&?:".indexOf(source.charAt(previous)) < 0 && !source.startsWith("=>", previous - 1);
                }
                case 'i' -> i > first && (startsWithKeyword(i, "in") || startsWithKeyword(i, "instanceof"))
                        && source.charAt(previousNonWhitespace(i - 1)) != '.';
                case '<' -> matchingAngle(i) < 0;
                default -> false;
            };
        }

        private boolean typeObjectBraceAt(int braceStart, int typeStart, boolean conditionalType) {
            if (braceStart == NekoSourceLexerBase.skipCommentOrWhitespace(source, length, typeStart)) return true;
            int previous = previousNonWhitespace(braceStart - 1);
            if (previous < 0) return false;
            char c = source.charAt(previous);
            if (c == '&' || c == '|') return true;
            if (conditionalType && (c == '?' || c == ':')) return true;
            if (c == '>' && previous > 0 && source.charAt(previous - 1) == '=') return true;
            if (isIdentifierPart(c)) {
                int wordStart = previous;
                while (wordStart > 0 && isIdentifierPart(source.charAt(wordStart - 1))) wordStart--;
                return source.substring(wordStart, previous + 1).equals("keyof");
            }
            return false;
        }

        private boolean definiteAssignmentAt(int bang) {
            int previous = previousNonWhitespace(bang - 1);
            int next = nextNonWhitespace(bang + 1);
            // Restrict the following delimiter to avoid consuming `!=`.
            return previous >= 0 && next < length && isIdentifierPart(source.charAt(previous)) && (source.charAt(next) == ':' || source.charAt(next) == ';');
        }

        /// Looks for a postfix non-null assertion, excluding `!=` and `!==`.
        private boolean nonNullAssertionAt(int bang) {
            int previous = previousNonWhitespace(bang - 1);
            if (previous < 0) return false;
            char pc = source.charAt(previous);
            if (!isIdentifierPart(pc) && pc != ')' && pc != ']') return false;
            if (bang + 1 >= length || source.charAt(bang + 1) != '=') {
                // Preserve prefix negation in expressions such as `return !!x`.
                return !keywordImmediatelyBefore(previous);
            }
            return false;
        }

        /// Checks whether the preceding identifier is a statement or operator keyword.
        private boolean keywordImmediatelyBefore(int end) {
            int start = end;
            while (start > 0 && isIdentifierPart(source.charAt(start - 1))) start--;
            if (start == end) return false;
            switch (source.substring(start, end + 1)) {
                case "return", "typeof", "case", "delete", "void",
                     "throw", "new", "do", "else", "yield", "await" -> { return true; }
                default -> { return false; }
            }
        }

        /// Treats `?` after an identifier and before `,` or `)` as an untyped optional
        /// parameter marker, rather than a ternary or optional chain.
        private boolean bareOptionalParameterAt(int question) {
            int previous = previousNonWhitespace(question - 1);
            if (previous < 0 || !isIdentifierPart(source.charAt(previous))) return false;
            int next = nextNonWhitespace(question + 1);
            return next < length && (source.charAt(next) == ',' || source.charAt(next) == ')');
        }

        private int statementOrBlockDeclarationEnd(int start) {
            int bodyStart = -1;
            int i = start;
            while (i < length) {
                char c = source.charAt(i);
                if (c == '\'' || c == '"') {
                    i = skipString(i, c);
                    continue;
                }
                if (c == '`') {
                    i = skipTemplate(i);
                    continue;
                }
                if (c == '{') {
                    bodyStart = i;
                    break;
                }
                if (c == ';' || c == '\n' || c == '\r') return i + 1;
                i++;
            }
            if (bodyStart < 0) return statementEnd(start);
            if (conditionalTypeAliasBefore(start, bodyStart)) return statementEnd(start);
            int bodyEnd = matchingCloseBrace(bodyStart);
            if (bodyEnd < 0) return length;
            // A type alias may continue past the matched body (e.g. `type A = { .. } | B`
            // or `{ .. }[]`): keep consuming to the statement end so no type residue leaks
            // into the erased JS. A real statement boundary (newline, `}`) ends as before.
            int after = bodyEnd + 1;
            while (after < length && (source.charAt(after) == ' ' || source.charAt(after) == '\t')) after++;
            if (after < length) {
                char c = source.charAt(after);
                if (c == '|' || c == '&' || c == '[' || c == '.' || c == '(' || c == ';') {
                    return statementEnd(after);
                }
            }
            return bodyEnd + 1;
        }

        private boolean conditionalTypeAliasBefore(int start, int before) {
            int keyword = nextNonWhitespace(start);
            if (startsWithKeyword(keyword, "export")) keyword = nextNonWhitespace(keyword + "export".length());
            if (!startsWithKeyword(keyword, "type")) return false;

            int angle = 0;
            int paren = 0;
            int bracket = 0;
            boolean sawExtends = false;
            int i = start;
            int lexState = NekoSourceLexerBase.STATE_REGEX_ALLOWED;
            while (i < before) {
                char c = source.charAt(i);
                if (c == '\'' || c == '"') {
                    i = skipString(i, c);
                    lexState = NekoSourceLexerBase.STATE_AFTER_VALUE;
                    continue;
                }
                if (c == '`') {
                    i = skipTemplate(i);
                    lexState = NekoSourceLexerBase.STATE_AFTER_VALUE;
                    continue;
                }
                if (c == '/') {
                    int skipped = skipSlash(i, lexState);
                    lexState = NekoSourceLexerBase.stateAfterSlash(source, length, i, lexState, skipped);
                    if (skipped != i) { i = skipped; continue; }
                    i++;
                    continue;
                }
                if (c == '<') angle++;
                else if (c == '>' && angle > 0) angle--;
                else if (c == '(') paren++;
                else if (c == ')' && paren > 0) paren--;
                else if (c == '[') bracket++;
                else if (c == ']' && bracket > 0) bracket--;
                if (angle == 0 && paren == 0 && bracket == 0) {
                    if (isIdentifierStart(c)) {
                        int end = readIdentifierEnd(i + 1);
                        if (end - i == 7 && startsWithKeyword(i, "extends")) sawExtends = true;
                        lexState = NekoSourceLexerBase.stateAfterIdentifier(source, i, end, lexState);
                        i = end;
                        continue;
                    }
                    if (sawExtends && c == '?' && !(i + 1 < before && (source.charAt(i + 1) == '.' || source.charAt(i + 1) == '?'))) {
                        return true;
                    }
                } else if (isIdentifierStart(c)) {
                    int end = readIdentifierEnd(i + 1);
                    lexState = NekoSourceLexerBase.stateAfterIdentifier(source, i, end, lexState);
                    i = end;
                    continue;
                }
                if (c >= '0' && c <= '9') {
                    i = skipNumberLiteral(source, before, i, lexState != NekoSourceLexerBase.STATE_AFTER_DOT);
                    lexState = NekoSourceLexerBase.STATE_AFTER_VALUE;
                    continue;
                }
                if (NekoSourceLexerBase.isUpdateOperator(source, before, i)) {
                    lexState = NekoSourceLexerBase.STATE_AFTER_VALUE;
                    i += 2;
                    continue;
                }
                if (NekoSourceLexerBase.isSpreadOperator(source, before, i)) {
                    lexState = NekoSourceLexerBase.STATE_REGEX_ALLOWED;
                    i += 3;
                    continue;
                }
                lexState = NekoSourceLexerBase.stateAfterChar(c, lexState);
                i++;
            }
            return false;
        }

        private int statementEnd(int start) {
            int i = start;
            int paren = 0;
            int bracket = 0;
            int brace = 0;
            while (i < length) {
                char c = source.charAt(i);
                if (c == '\'' || c == '"') {
                    i = skipString(i, c);
                    continue;
                }
                if (c == '`') {
                    i = skipTemplate(i);
                    continue;
                }
                if (c == '(') paren++;
                else if (c == ')' && paren > 0) paren--;
                else if (c == '[') bracket++;
                else if (c == ']' && bracket > 0) bracket--;
                else if (c == '{') brace++;
                else if (c == '}' && brace > 0) brace--;
                if (paren == 0 && bracket == 0 && brace == 0 && (c == ';' || c == '\n' || c == '\r')) return i + 1;
                i++;
            }
            return i;
        }

        private int matchingCloseBrace(int open) {
            int depth = 0;
            int i = open;
            while (i < length) {
                char c = source.charAt(i);
                if (c == '\'' || c == '"') {
                    i = skipString(i, c);
                    continue;
                }
                if (c == '`') {
                    i = skipTemplate(i);
                    continue;
                }
                if (c == '{') depth++;
                else if (c == '}') {
                    depth--;
                    if (depth == 0) return i;
                }
                i++;
            }
            return -1;
        }

        private int matchingAngle(int open) {
            int depth = 0;
            int nested = 0;
            boolean conditional = false;
            for (int i = open; i < length; i++) {
                char c = source.charAt(i);
                if (c == '\'' || c == '"') {
                    i = skipString(i, c) - 1;
                } else if (c == '`') {
                    i = skipTemplate(i) - 1;
                } else if (c == '/' && (source.startsWith("//", i) || source.startsWith("/*", i))) {
                    i = skipTrivia(i) - 1;
                } else if (c == '<') {
                    depth++;
                } else if (c == '>' && source.charAt(i - 1) != '=') {
                    if (--depth == 0) return nested == 0 ? i : -1;
                } else if ("([{".indexOf(c) >= 0) {
                    nested++;
                } else if (")]}".indexOf(c) >= 0) {
                    if (--nested < 0) return -1;
                } else if (nested == 0 && (c == '\n' || c == '\r')) {
                    int next = skipTrivia(i + 1);
                    if (next >= length || ("<,|&?:".indexOf(source.charAt(previousNonWhitespace(i - 1))) < 0
                            && ">,|&?:".indexOf(source.charAt(next)) < 0 && !startsWithKeyword(next, "extends"))) return -1;
                    i = next - 1;
                } else if (c == 'e' && startsWithKeyword(i, "extends")) {
                    conditional = true;
                } else if (nested == 0 && (c == ';' || (c == '?' && !conditional))) {
                    return -1;
                } else if ("!*/%^".indexOf(c) >= 0 || source.startsWith("==", i) || source.startsWith("&&", i)
                        || source.startsWith("||", i) || source.startsWith("??", i)) {
                    return -1;
                } else if ((c == '+' || c == '-') && nested == 0
                        && "|&?:<,=".indexOf(source.charAt(previousNonWhitespace(i - 1))) < 0) {
                    return -1;
                }
            }
            return -1;
        }

        /** Returns the end of a bodyless function signature, including newline-terminated overloads. */
        private int functionOverloadEnd(int wordEnd) {
            int i = nextNonWhitespace(wordEnd);
            if (i < length && source.charAt(i) == '*') i = nextNonWhitespace(i + 1); // generator
            if (i < length && isIdentifierStart(source.charAt(i))) i = readIdentifierEnd(i + 1); // the name
            i = nextNonWhitespace(i);
            if (i < length && source.charAt(i) == '<') { // generic parameters <T>
                int closeAngle = matchingAngle(i);
                if (closeAngle < 0) return -1;
                i = nextNonWhitespace(closeAngle + 1);
            }
            if (i >= length || source.charAt(i) != '(') return -1;
            int close = matchingParen(source, i);
            if (close < 0) return -1;
            int after = nextNonWhitespace(close + 1);
            if (after < length && source.charAt(after) == ':') { // return type annotation
                after = typeExpressionEnd(after + 1);
            } else after = close + 1;
            return bodylessSignatureEnd(after);
        }

        /// Returns the end of a bodyless method signature without consuming ordinary calls in class fields or methods.
        private int methodOverloadEnd(int nameStart, int nameEnd) {
            if (!insideClassBody(nameStart) || !methodMemberPrefix(nameStart)) return -1;
            int i = nextNonWhitespace(nameEnd);
            if (i < length && source.charAt(i) == '?') i = nextNonWhitespace(i + 1);
            if (i < length && source.charAt(i) == '<') {
                int closeAngle = matchingAngle(i);
                if (closeAngle < 0) return -1;
                i = nextNonWhitespace(closeAngle + 1);
            }
            if (i >= length || source.charAt(i) != '(') return -1;
            int close = matchingParen(source, i);
            if (close < 0) return -1;
            int after = nextNonWhitespace(close + 1);
            boolean hasReturnType = after < length && source.charAt(after) == ':';
            if (hasReturnType && isTernaryColon(after)) return -1;
            if (hasReturnType) {
                after = typeExpressionEnd(after + 1);
            } else after = close + 1;
            return bodylessSignatureEnd(after);
        }

        /** A body on the next line remains an implementation; trivia alone can terminate an overload. */
        private int bodylessSignatureEnd(int afterSignature) {
            int next = afterSignature;
            boolean lineBreak = false;
            while (next < length) {
                char c = source.charAt(next);
                if (Character.isWhitespace(c)) {
                    lineBreak |= c == '\n' || c == '\r';
                    next++;
                } else if (c == '/' && next + 1 < length && source.charAt(next + 1) == '/') {
                    next = NekoSourceLexerBase.skipLineComment(source, length, next + 2);
                } else if (c == '/' && next + 1 < length && source.charAt(next + 1) == '*') {
                    int end = NekoSourceLexerBase.skipBlockComment(source, length, next + 2);
                    for (int i = next; i < end; i++) {
                        lineBreak |= source.charAt(i) == '\n' || source.charAt(i) == '\r';
                    }
                    next = end;
                } else break;
            }
            if (next < length && source.charAt(next) == ';') return next + 1;
            if (next < length && "{=|&[.?:".indexOf(source.charAt(next)) >= 0) return -1;
            return lineBreak ? next : -1;
        }

        private boolean methodMemberPrefix(int nameStart) {
            int previous = previousNonWhitespace(nameStart - 1);
            // A previous overload can end with a type rather than a semicolon. An expression operator
            // before the new line still belongs to a field initializer and cannot introduce a method.
            if (previous >= 0 && (isIdentifierPart(source.charAt(previous))
                    || "]>)".indexOf(source.charAt(previous)) >= 0)) {
                for (int i = previous + 1; i < nameStart; i++) {
                    if (source.charAt(i) == '\n' || source.charAt(i) == '\r') return true;
                }
            }
            while (previous >= 0 && isIdentifierPart(source.charAt(previous))) {
                int wordEnd = previous + 1;
                int wordStart = previous;
                while (wordStart > 0 && isIdentifierPart(source.charAt(wordStart - 1))) wordStart--;
                String word = source.substring(wordStart, wordEnd);
                if (!word.equals("public") && !word.equals("private") && !word.equals("protected")
                        && !word.equals("static") && !word.equals("readonly") && !word.equals("abstract")
                        && !word.equals("async") && !word.equals("override") && !word.equals("declare")
                        && !word.equals("get") && !word.equals("set")) return false;
                previous = previousNonWhitespace(wordStart - 1);
            }
            return previous >= 0 && "{};*".indexOf(source.charAt(previous)) >= 0;
        }

        /** Checks pre-scanned class-body ranges so an ordinary call inside a method is not mistaken for an overload. */
        private boolean insideClassBody(int position) {
            int open = innermostBraceOpenAt(position);
            if (open < 0) return false;
            int low = 0;
            int high = classBodies.size() - 1;
            while (low <= high) {
                int middle = (low + high) >>> 1;
                int candidate = classBodies.get(middle).open();
                if (candidate == open) return true;
                if (candidate < open) low = middle + 1;
                else high = middle - 1;
            }
            return false;
        }

        private int innermostBraceOpenAt(int position) {
            int low = 0;
            int high = braceRanges.size() - 1;
            int candidate = -1;
            while (low <= high) {
                int middle = (low + high) >>> 1;
                if (braceRanges.get(middle).open() <= position) {
                    candidate = middle;
                    low = middle + 1;
                } else {
                    high = middle - 1;
                }
            }
            for (int i = candidate; i >= 0; i--) {
                BraceRange range = braceRanges.get(i);
                if (range.close() > position) return range.open();
            }
            return -1;
        }

        private int classBodyOpenAfter(int keywordEnd) {
            int i = NekoSourceLexerBase.skipCommentOrWhitespace(source, length, keywordEnd);
            if (i < length && source.charAt(i) == '{') return i;
            if (i < length && isIdentifierStart(source.charAt(i)) && !startsWithKeyword(i, "extends")) {
                i = NekoSourceLexerBase.skipCommentOrWhitespace(source, length, readIdentifierEnd(i + 1));
            } else if (i >= length || (source.charAt(i) != '<' && !startsWithKeyword(i, "extends"))) {
                return -1;
            }

            int angle = 0;
            int paren = 0;
            int bracket = 0;
            int braceDepth = 0;
            int nestedClasses = 0;
            LexTracker lex = new LexTracker();
            while (i < length) {
                char c = source.charAt(i);
                if (c == '\'' || c == '"') {
                    i = skipString(i, c);
                    lex.onValue();
                    continue;
                }
                if (c == '`') {
                    i = skipTemplate(i);
                    lex.onValue();
                    continue;
                }
                if (c == '/') {
                    int skipped = skipSlash(i, lex.state);
                    lex.onSlash(source, length, i, skipped);
                    if (skipped != i) { i = skipped; continue; }
                    i++;
                    continue;
                }
                if (c == '=' && i + 1 < length && source.charAt(i + 1) == '>') {
                    lex.onArrow();
                    i += 2;
                    continue;
                }
                if (braceDepth > 0) {
                    if (c == '{') {
                        braceDepth++;
                        lex.onOpenBrace();
                        i++;
                        continue;
                    }
                    if (c == '}') {
                        braceDepth--;
                        lex.onCloseBrace();
                        i++;
                        continue;
                    }
                } else {
                    if (c == '<') {
                        angle++;
                        lex.onChar(source, length, i, c);
                        i++;
                        continue;
                    }
                    if (c == '>' && angle > 0) {
                        angle--;
                        lex.onChar(source, length, i, c);
                        i++;
                        continue;
                    }
                    if (c == '(') {
                        paren++;
                        lex.onChar(source, length, i, c);
                        i++;
                        continue;
                    }
                    if (c == ')' && paren > 0) {
                        paren--;
                        lex.onChar(source, length, i, c);
                        i++;
                        continue;
                    }
                    if (c == '[') {
                        bracket++;
                        lex.onChar(source, length, i, c);
                        i++;
                        continue;
                    }
                    if (c == ']' && bracket > 0) {
                        bracket--;
                        lex.onChar(source, length, i, c);
                        i++;
                        continue;
                    }
                    if (c == '{') {
                        if (angle == 0 && paren == 0 && bracket == 0) {
                            if (nestedClasses == 0) return i;
                            nestedClasses--;
                            braceDepth = 1;
                        }
                        lex.onOpenBrace();
                        i++;
                        continue;
                    }
                    if (c == '}') {
                        if (angle == 0 && paren == 0 && bracket == 0) return -1;
                        lex.onCloseBrace();
                        i++;
                        continue;
                    }
                    if ((c == ';' || c == ':') && angle == 0 && paren == 0 && bracket == 0) {
                        return -1;
                    }
                }
                if (isIdentifierStart(c)) {
                    int end = readIdentifierEnd(i + 1);
                    if (braceDepth == 0 && angle == 0 && paren == 0 && bracket == 0
                            && lex.state != NekoSourceLexerBase.STATE_AFTER_DOT
                            && end - i == 5
                            && startsWithKeyword(i, "class")) {
                        nestedClasses++;
                    }
                    lex.onIdentifier(source, i, end);
                    i = end;
                    continue;
                }
                if (c >= '0' && c <= '9') {
                    i = skipNumberLiteral(source, length, i, lex.state != NekoSourceLexerBase.STATE_AFTER_DOT);
                    lex.onValue();
                    continue;
                }
                if (NekoSourceLexerBase.isUpdateOperator(source, length, i)) {
                    lex.onUpdateOperator();
                    i += 2;
                    continue;
                }
                if (NekoSourceLexerBase.isSpreadOperator(source, length, i)) {
                    lex.onSpreadOperator();
                    i += 3;
                    continue;
                }
                lex.onChar(source, length, i, c);
                i++;
            }
            return -1;
        }

        private int skipSlash(int slash, int lexState) {
            return NekoSourceLexerBase.skipSlash(source, length, slash, lexState);
        }

        private int skipString(int start, char quote) {
            return NekoSourceLexerBase.skipString(source, length, start, quote);
        }

        private int skipTemplate(int start) {
            return NekoSourceLexerBase.skipTemplate(source, length, start);
        }

        private int nextNonWhitespace(int index) {
            return NekoSourceLexerBase.nextNonWhitespace(source, length, index);
        }

        private int previousNonWhitespace(int index) {
            return NekoSourceLexerBase.previousNonWhitespace(source, length, index);
        }

        private int readIdentifierEnd(int start) {
            return NekoSourceLexerBase.readIdentifierEnd(source, length, start);
        }

        private boolean startsWithKeyword(int start, String keyword) {
            return NekoSourceLexerBase.startsWithKeyword(source, length, start, keyword);
        }

        private boolean isIdentifierStart(char c) {
            return NekoSourceLexerBase.isIdentifierStart(c);
        }

        private boolean isIdentifierPart(char c) {
            return NekoSourceLexerBase.isIdentifierPart(c);
        }

        private void eraseRange(int start, int end) {
            int safeEnd = Math.min(length, Math.max(start, end));
            for (int i = start; i < safeEnd; i++) {
                char c = source.charAt(i);
                if (c != '\n' && c != '\r') {
                    out.setCharAt(i, ' ');
                }
            }
        }

        private NekoCompileException unsupported(String syntax, int index) {
            String hint;
            if (syntax.contains("decorator")) {
                hint = "Decorators are not supported: NekoJS is a scripting engine, not a TypeScript framework. Replace the decorator with a plain function call (e.g. wrap your class/function with a helper instead of @Decorator).";
            } else {
                hint = "Use plain erasable TypeScript or register a compiler plugin for this syntax.";
            }
            int[] lc = positions().location(index);
            return new NekoCompileException("Unsupported TypeScript syntax '" + syntax + "' in " + file + " at "
                    + lc[0] + ":" + lc[1] + ". " + hint, lc[0], lc[1]);
        }

        /// Typed diagnostic: keeps the message text and the authored line/column.
        /// A negative index means "position unknown" and is published as such — never as 1:1.
        private NekoCompileException diagnostic(String message, int index) {
            int[] lc = positions().location(index);
            return new NekoCompileException(message, lc[0], lc[1]);
        }
    }
}
