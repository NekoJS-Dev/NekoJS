package com.tkisor.nekojs.core.compiler;

import java.util.function.IntConsumer;

/// Shared zero-allocation lexical helpers for scanning JS/TS strings, templates, comments,
/// regex literals, identifiers, and 1-based line/column positions over any `CharSequence`.
public final class NekoSourceLexerBase {
    /// Forward lexical state where a `/` may start a regular expression literal.
    public static final int STATE_REGEX_ALLOWED = 0;
    /// Forward lexical state immediately after a value/operand, where a `/` is division.
    public static final int STATE_AFTER_VALUE = 1;
    /// Forward lexical state immediately after a property-access `.`, where `/` is division and
    /// the following identifier is a property name rather than a keyword.
    public static final int STATE_AFTER_DOT = 2;

    private NekoSourceLexerBase() {}

    public static int skipString(CharSequence source, int length, int start, char quote) {
        int i = start + 1;
        while (i < length) {
            char c = source.charAt(i);
            if (c == '\\') {
                i += 2;
                continue;
            }
            if (c == quote) return i + 1;
            i++;
        }
        return length;
    }

    /// Decodes a quoted ECMAScript token, returning null for incomplete escapes.
    public static String decodeString(String s) {
        if (s.length() < 2 || s.charAt(0) != s.charAt(s.length() - 1)) return null;
        if (s.indexOf('\\') < 0) return s.substring(1, s.length() - 1);
        StringBuilder out = new StringBuilder();
        for (int i = 1; i < s.length() - 1; i++) {
            char c = s.charAt(i);
            if (c != '\\') { out.append(c); continue; }
            if (++i >= s.length() - 1) return null;
            c = s.charAt(i);
            switch (c) {
                case 'r' -> out.append('\r');
                case 't' -> out.append('\t');
                case 'n' -> out.append('\n');
                case 'b' -> out.append('\b');
                case 'f' -> out.append('\f');
                case 'v' -> out.append('\u000b');
                case '0' -> out.append('\0');
                case '\r' -> { if (s.charAt(i + 1) == '\n') i++; }
                case '\n', '\u2028', '\u2029' -> {}
                case 'u', 'x' -> {
                    boolean braces = c == 'u' && s.charAt(i + 1) == '{';
                    int begin = i + (braces ? 2 : 1);
                    int end = braces ? s.indexOf('}', begin) : begin + (c == 'u' ? 4 : 2);
                    if (end < begin || end >= s.length()) return null;
                    try {
                        out.appendCodePoint(Integer.parseInt(s, begin, end, 16));
                    } catch (IllegalArgumentException invalid) {
                        return null;
                    }
                    i = braces ? end : end - 1;
                }
                default -> out.append(c);
            }
        }
        return out.toString();
    }

    public static int skipTemplate(CharSequence source, int length, int start) {
        return skipTemplate(source, length, start, null);
    }

    /// Reports `@` tokens in interpolated code, never in template text or other literals.
    static int skipTemplate(CharSequence source, int length, int start, IntConsumer onAtToken) {
        int i = start + 1;
        while (i < length) {
            char c = source.charAt(i);
            if (c == '\\') {
                i += 2;
                continue;
            }
            if (c == '`') return i + 1;
            if (c == '$' && i + 1 < length && source.charAt(i + 1) == '{') {
                i = skipTemplateExpression(source, length, i + 2, onAtToken);
                continue;
            }
            i++;
        }
        return length;
    }

    /// A regex may start a statement after a control header or the iterable of a for-of loop.
    static final class ControlHeaders {
        private record Header(int depth, boolean forLoop, Header parent) {}

        private int depth;
        private Header current;

        boolean onIdentifier(CharSequence source, int length, int start, int end, int state) {
            if (state == STATE_AFTER_DOT) return false;
            int size = end - start;
            if (size == 2 && matchesWord(source, start, "of")) {
                return current != null && current.forLoop && current.depth == depth && state == STATE_AFTER_VALUE;
            }
            boolean forLoop = size == 3 && matchesWord(source, start, "for");
            if (forLoop || size == 2 && matchesWord(source, start, "if")
                    || size == 5 && matchesWord(source, start, "while")
                    || size == 4 && matchesWord(source, start, "with")) {
                int next = skipCommentOrWhitespace(source, length, end);
                if (next < length && source.charAt(next) == '(') {
                    current = new Header(depth + 1, forLoop, current);
                }
            }
            return false;
        }

        void open() {
            depth++;
        }

        boolean closesHeader() {
            boolean closes = current != null && current.depth == depth;
            if (closes) current = current.parent;
            if (depth > 0) depth--;
            return closes;
        }
    }

    private static int skipTemplateExpression(CharSequence source, int length, int start, IntConsumer onAtToken) {
        int i = start;
        int braceDepth = 1;
        ControlHeaders headers = onAtToken == null ? null : new ControlHeaders();
        int state = STATE_REGEX_ALLOWED;
        while (i < length) {
            char c = source.charAt(i);
            if (c == '\'' || c == '"') {
                i = skipString(source, length, i, c);
                state = STATE_AFTER_VALUE;
                continue;
            }
            if (c == '@' && onAtToken != null) onAtToken.accept(i);
            if (c == '`') {
                i = skipTemplate(source, length, i, onAtToken);
                state = STATE_AFTER_VALUE;
                continue;
            }
            if (c == '/') {
                int skipped = skipSlash(source, length, i, state);
                state = stateAfterSlash(source, length, i, state, skipped);
                if (skipped != i) {
                    i = skipped;
                    continue;
                }
                i++;
                continue;
            }
            if (c == '{') {
                braceDepth++;
                state = STATE_REGEX_ALLOWED;
                i++;
                continue;
            }
            if (c == '}') {
                braceDepth--;
                if (braceDepth == 0) return i + 1;
                state = STATE_REGEX_ALLOWED;
                i++;
                continue;
            }
            if (isIdentifierStart(c)) {
                int end = readIdentifierEnd(source, length, i + 1);
                state = headers != null && headers.onIdentifier(source, length, i, end, state)
                        ? STATE_REGEX_ALLOWED : stateAfterIdentifier(source, i, end, state);
                i = end;
                continue;
            }
            if (c >= '0' && c <= '9') {
                i = readIdentifierEnd(source, length, i + 1);
                state = STATE_AFTER_VALUE;
                continue;
            }
            if (isUpdateOperator(source, length, i)) {
                state = STATE_AFTER_VALUE;
                i += 2;
                continue;
            }
            if (isSpreadOperator(source, length, i)) {
                state = STATE_REGEX_ALLOWED;
                i += 3;
                continue;
            }
            if (headers != null && c == '(') headers.open();
            state = headers != null && c == ')' && headers.closesHeader()
                    ? STATE_REGEX_ALLOWED : stateAfterChar(c, state);
            i++;
        }
        return length;
    }

    public static boolean isLineTerminator(char c) {
        return c == '\n' || c == '\r' || c == '\u2028' || c == '\u2029';
    }

    public static int skipLineComment(CharSequence source, int length, int start) {
        int i = start;
        while (i < length && !isLineTerminator(source.charAt(i))) i++;
        return i;
    }

    public static int skipBlockComment(CharSequence source, int length, int start) {
        int i = start;
        while (i + 1 < length) {
            if (source.charAt(i) == '*' && source.charAt(i + 1) == '/') return i + 2;
            i++;
        }
        return length;
    }

    public static int skipRegex(CharSequence source, int length, int start) {
        int i = start;
        boolean inClass = false;
        while (i < length) {
            char c = source.charAt(i);
            if (c == '\\') {
                i += 2;
                continue;
            }
            if (c == '[') inClass = true;
            else if (c == ']') inClass = false;
            else if (c == '/' && !inClass) {
                i++;
                while (i < length && isIdentifierPart(source.charAt(i))) i++;
                return i;
            }
            i++;
        }
        return length;
    }

    /// Skips whitespace, `//` line comments, and `/* ... */` block comments starting at `index`.
    public static int skipCommentOrWhitespace(CharSequence source, int length, int index) {
        int i = Math.max(0, index);
        while (i < length) {
            char c = source.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
                continue;
            }
            if (c == '/' && i + 1 < length) {
                char next = source.charAt(i + 1);
                if (next == '/') {
                    i = skipLineComment(source, length, i + 2);
                    continue;
                }
                if (next == '*') {
                    i = skipBlockComment(source, length, i + 2);
                    continue;
                }
            }
            break;
        }
        return i;
    }

    /// Scans backward from `index`, skipping whitespace as well as line and block comments while
    /// respecting string, template, and regex literals on the same line (so `"http://..."` is not
    /// misclassified as a line comment).
    public static int previousNonTrivia(CharSequence source, int length, int index) {
        int i = Math.min(index, length - 1);
        while (i >= 0) {
            while (i >= 0 && Character.isWhitespace(source.charAt(i))) i--;
            if (i < 0) return -1;

            int lineStart = i;
            while (lineStart > 0 && !isLineTerminator(source.charAt(lineStart - 1))) {
                lineStart--;
            }

            int commentStart = -1;
            int closedBlockStart = -1;
            boolean coveredByRegex = false;
            int lineState = STATE_REGEX_ALLOWED;
            int j = lineStart;
            int limit = i + 1;
            while (j < limit) {
                char c = source.charAt(j);
                if (c == '\'' || c == '"') {
                    j = skipString(source, limit, j, c);
                    lineState = STATE_AFTER_VALUE;
                    continue;
                }
                if (c == '`') {
                    j = skipTemplate(source, limit, j);
                    lineState = STATE_AFTER_VALUE;
                    continue;
                }
                if (c == '/' && j + 1 < limit) {
                    char next = source.charAt(j + 1);
                    if (next == '/') {
                        commentStart = j;
                        break;
                    }
                    if (next == '*') {
                        int blockEnd = skipBlockComment(source, limit, j + 2);
                        if (blockEnd == limit && i >= j + 3 && source.charAt(i) == '/' && source.charAt(i - 1) == '*') {
                            closedBlockStart = j;
                        }
                        j = blockEnd;
                        continue;
                    }
                    if (lineState == STATE_REGEX_ALLOWED) {
                        int regexEnd = skipRegexOnLine(source, limit, j);
                        if (regexEnd != j) {
                            if (regexEnd >= limit) {
                                coveredByRegex = true;
                            }
                            j = regexEnd;
                            lineState = STATE_AFTER_VALUE;
                            continue;
                        }
                    }
                    lineState = STATE_REGEX_ALLOWED;
                    j++;
                    continue;
                }
                if (isIdentifierStart(c)) {
                    int end = readIdentifierEnd(source, limit, j + 1);
                    lineState = stateAfterIdentifier(source, j, end, lineState);
                    j = end;
                    continue;
                }
                if (c >= '0' && c <= '9') {
                    j = readIdentifierEnd(source, limit, j + 1);
                    lineState = STATE_AFTER_VALUE;
                    continue;
                }
                if (isUpdateOperator(source, limit, j)) {
                    lineState = STATE_AFTER_VALUE;
                    j += 2;
                    continue;
                }
                if (isSpreadOperator(source, limit, j)) {
                    lineState = STATE_REGEX_ALLOWED;
                    j += 3;
                    continue;
                }
                lineState = stateAfterChar(c, lineState);
                j++;
            }

            if (commentStart >= 0) {
                i = commentStart - 1;
                continue;
            }
            if (closedBlockStart >= 0) {
                i = closedBlockStart - 1;
                continue;
            }
            if (!coveredByRegex && i > 0 && source.charAt(i) == '/' && source.charAt(i - 1) == '*') {
                i -= 2;
                while (i > 0 && !(source.charAt(i - 1) == '/' && source.charAt(i) == '*')) i--;
                i -= 2;
                continue;
            }
            return i;
        }
        return -1;
    }

    /// Uses the preceding non-trivia token to distinguish a likely JS/TS regex literal from division.
    public static boolean looksLikeRegexStart(CharSequence source, int slash) {
        return looksLikeRegexStart(source, source.length(), slash);
    }

    /// Returns whether the `/` at `slash` within `source[0..length)` begins a JS/TS regular
    /// expression literal rather than division.
    public static boolean looksLikeRegexStart(CharSequence source, int length, int slash) {
        int previous = previousNonTrivia(source, length, slash - 1);
        return looksLikeRegexAfter(source, previous);
    }

    /// Updates the forward lexical state after consuming a `/` via {@link #skipSlash(CharSequence, int, int, int)}.
    /// Comments preserve `state`; consumed regex literals transition to `STATE_AFTER_VALUE`;
    /// division operators transition to `STATE_REGEX_ALLOWED`.
    public static int stateAfterSlash(CharSequence source, int length, int slash, int state, int skipped) {
        if (skipped == slash) return STATE_REGEX_ALLOWED;
        char next = source.charAt(slash + 1);
        if (next == '/' || next == '*') return state;
        return STATE_AFTER_VALUE;
    }

    /// Updates the forward lexical state after consuming the identifier `source[start..end)`.
    public static int stateAfterIdentifier(CharSequence source, int start, int end, int state) {
        if (state == STATE_AFTER_DOT) return STATE_AFTER_VALUE;
        return isRegexPrecedingKeywordWord(source, start, end) ? STATE_REGEX_ALLOWED : STATE_AFTER_VALUE;
    }

    /// Updates the forward lexical state for a single non-identifier, non-comment character `c`.
    /// Callers must handle `++`, `--`, and `...` before invoking this helper.
    public static int stateAfterChar(char c, int state) {
        if (Character.isWhitespace(c)) return state;
        if (c == '.') return STATE_AFTER_DOT;
        return isRegexPrecedingPunctuation(c) ? STATE_REGEX_ALLOWED : STATE_AFTER_VALUE;
    }

    /// Returns whether `source` has a `++` or `--` update operator starting at `index`.
    public static boolean isUpdateOperator(CharSequence source, int length, int index) {
        if (index + 1 >= length) return false;
        char c = source.charAt(index);
        return (c == '+' || c == '-') && source.charAt(index + 1) == c;
    }

    /// Returns whether `source` has a `...` spread/rest operator starting at `index`.
    public static boolean isSpreadOperator(CharSequence source, int length, int index) {
        return index + 2 < length
                && source.charAt(index) == '.'
                && source.charAt(index + 1) == '.'
                && source.charAt(index + 2) == '.';
    }

    private static boolean isRegexPrecedingPunctuation(char c) {
        return "=(:,[!&|?;{}<>+-*/%^~".indexOf(c) >= 0;
    }

    private static boolean looksLikeRegexAfter(CharSequence source, int previous) {
        if (previous < 0) return true;
        char c = source.charAt(previous);
        if ((c == '+' || c == '-') && previous > 0 && source.charAt(previous - 1) == c) {
            return false;
        }
        if (isRegexPrecedingPunctuation(c)) return true;
        if (!isIdentifierPart(c)) return false;
        int start = previous;
        while (start > 0 && isIdentifierPart(source.charAt(start - 1))) start--;
        return isRegexPrecedingKeyword(source, start, previous + 1);
    }

    private static boolean isRegexPrecedingKeyword(CharSequence source, int start, int end) {
        // Property access such as `obj.return / 2` is division, never a regex literal.
        int beforeWord = previousNonWhitespace(source, start, start - 1);
        if (beforeWord >= 0 && source.charAt(beforeWord) == '.'
                && !(beforeWord >= 2 && source.charAt(beforeWord - 1) == '.' && source.charAt(beforeWord - 2) == '.')) {
            return false;
        }
        return isRegexPrecedingKeywordWord(source, start, end);
    }

    private static boolean isRegexPrecedingKeywordWord(CharSequence source, int start, int end) {
        return switch (end - start) {
            case 2 -> matchesWord(source, start, "in") || matchesWord(source, start, "do");
            case 3 -> matchesWord(source, start, "new");
            case 4 -> matchesWord(source, start, "case") || matchesWord(source, start, "void")
                    || matchesWord(source, start, "else");
            case 5 -> matchesWord(source, start, "throw") || matchesWord(source, start, "yield")
                    || matchesWord(source, start, "await");
            case 6 -> matchesWord(source, start, "return") || matchesWord(source, start, "typeof")
                    || matchesWord(source, start, "delete");
            case 10 -> matchesWord(source, start, "instanceof");
            default -> false;
        };
    }

    private static boolean matchesWord(CharSequence source, int start, String word) {
        for (int i = 0; i < word.length(); i++) {
            if (source.charAt(start + i) != word.charAt(i)) return false;
        }
        return true;
    }

    public static int previousNonWhitespace(CharSequence source, int length, int index) {
        int i = Math.min(index, length - 1);
        while (i >= 0 && Character.isWhitespace(source.charAt(i))) i--;
        return i;
    }

    public static int nextNonWhitespace(CharSequence source, int length, int index) {
        int i = Math.max(0, index);
        while (i < length && Character.isWhitespace(source.charAt(i))) i++;
        return i;
    }

    public static int readIdentifierEnd(CharSequence source, int length, int start) {
        int i = start;
        while (i < length && isIdentifierPart(source.charAt(i))) i++;
        return i;
    }

    public static boolean startsWithKeyword(CharSequence source, int length, int start, String keyword) {
        int kwLen = keyword.length();
        if (start < 0 || start + kwLen > length) return false;
        for (int i = 0; i < kwLen; i++) {
            if (source.charAt(start + i) != keyword.charAt(i)) return false;
        }
        boolean before = start == 0 || !isIdentifierPart(source.charAt(start - 1));
        boolean after = start + kwLen >= length || !isIdentifierPart(source.charAt(start + kwLen));
        return before && after;
    }

    public static boolean isIdentifierStart(char c) {
        return Character.isUnicodeIdentifierStart(c) || c == '$' || c == '_';
    }

    public static boolean isIdentifierPart(char c) {
        return Character.isUnicodeIdentifierPart(c) || c == '$' || c == '_';
    }

    /// Computes the 1-based `{line, column}` position for `offset` in `source`.
    public static int[] lineColumn(CharSequence source, int offset) {
        return lineColumn(source, source.length(), offset);
    }

    /// Computes the 1-based `{line, column}` position for `offset` within `source[0..length)`.
    public static int[] lineColumn(CharSequence source, int length, int offset) {
        int clamped = Math.min(Math.max(offset, 0), length);
        int line = 1;
        int column = 1;
        for (int i = 0; i < clamped; i++) {
            char c = source.charAt(i);
            if (isLineTerminator(c)) {
                if (c == '\r' && i + 1 < clamped && source.charAt(i + 1) == '\n') i++;
                line++;
                column = 1;
            } else {
                column++;
            }
        }
        return new int[] {line, column};
    }

    public static String position(CharSequence source, int length, int index) {
        int[] lc = lineColumn(source, length, index);
        return lc[0] + ":" + lc[1];
    }

    /// Uses forward lexical `state` to classify `/` without rescanning earlier tokens.
    /// Scans past a comment or regex literal, or returns `slash` for division.
    public static int skipSlash(CharSequence source, int length, int slash, int state) {
        if (slash + 1 >= length) return slash;
        char next = source.charAt(slash + 1);
        if (next == '/') return skipLineComment(source, length, slash + 2);
        if (next == '*') return skipBlockComment(source, length, slash + 2);
        if (state == STATE_REGEX_ALLOWED) return skipRegexOnLine(source, length, slash);
        return slash;
    }

    public static int skipSlash(CharSequence source, int length, int slash) {
        if (slash + 1 >= length) return slash;
        char next = source.charAt(slash + 1);
        if (next == '/') return skipLineComment(source, length, slash + 2);
        if (next == '*') return skipBlockComment(source, length, slash + 2);
        if (looksLikeRegexStart(source, length, slash)) return skipRegexOnLine(source, length, slash);
        return slash;
    }

    private static int skipRegexOnLine(CharSequence source, int length, int slash) {
        int i = slash + 1;
        boolean inClass = false;
        while (i < length) {
            char c = source.charAt(i);
            if (c == '\\') {
                if (i + 1 < length && isLineTerminator(source.charAt(i + 1))) {
                    return slash;
                }
                i += 2;
                continue;
            }
            if (isLineTerminator(c)) return slash;
            if (c == '[') inClass = true;
            else if (c == ']') inClass = false;
            else if (c == '/' && !inClass) {
                i++;
                while (i < length && isIdentifierPart(source.charAt(i))) i++;
                return i;
            }
            i++;
        }
        return length;
    }
}
