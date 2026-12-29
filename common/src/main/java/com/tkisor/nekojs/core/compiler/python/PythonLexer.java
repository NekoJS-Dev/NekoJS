package com.tkisor.nekojs.core.compiler.python;

import com.tkisor.nekojs.api.compiler.ScriptCompileResult.Position;
import com.tkisor.nekojs.api.compiler.NekoCompileException;
import com.tkisor.nekojs.core.compiler.source.SourceText;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/// Tokenizes the Python subset, including indentation, logical lines and string prefixes.
/// Check both conventional tab stops and single-column indentation for ambiguous mixtures.
final class PythonLexer {
    private final SourceText source;
    private final String src;
    private int tokenStart;
    private final int n;
    private int pos;            // index into src
    private int line = 1;
    private int col = 1;        // 1-based column

    private record Indent(int width, int alternate) {}
    private final Deque<Indent> indentStack = new ArrayDeque<>();
    private final List<PythonToken> tokens = new ArrayList<>();
    private int parenDepth = 0;
    private boolean atLineStart = true;

    PythonLexer(String source) {
        this(new SourceText(null, source, true));
    }

    PythonLexer(SourceText source) {
        this.source = source;
        this.src = source.text();
        this.n = this.src.length();
        this.indentStack.push(new Indent(0, 0));
    }

    /// An interpolation starts inside braces, so whitespace never creates indentation tokens.
    static List<PythonToken> tokenizeInterpolation(String source) {
        PythonLexer lexer = new PythonLexer(source);
        lexer.parenDepth = 1;
        lexer.atLineStart = false;
        return lexer.tokenize();
    }

    List<PythonToken> tokenize() {
        if (src.startsWith("\uFEFF")) advance();
        while (pos < n) {
            tokenStart = pos;
            if (atLineStart && parenDepth == 0) {
                if (handleLineStart()) continue;
                tokenStart = pos;
            }
            char c = peek();
            if (isNewline(c)) {
                consumeNewline();
                continue;
            }
            if (c == ' ' || c == '\t' || c == '\f') { advance(); continue; }
            if (c == '\\') {
                // explicit line continuation: backslash-newline joins lines, emits no NEWLINE,
                // and must NOT set atLineStart (we are mid-expression).
                if (pos + 1 < n && isNewline(peek(1))) {
                    advance(); // backslash
                    advanceOverNewline();
                    continue;
                }
                throw error("unexpected '\\'");
            }
            if (c == '#') { skipComment(); continue; }
            if (isDigit(c) || (c == '.' && pos + 1 < n && isDigit(src.charAt(pos + 1)))) { lexNumber(); continue; }
            if (c == '"' || c == '\'') { lexString(false, false); continue; }
            if (isIdStart(src.codePointAt(pos))) { lexNameOrStringPrefix(); continue; }
            lexOperator();
        }
        tokenStart = pos;
        // end of input: close the last logical line if open
        if (!atLineStart) {
            add(PythonToken.Type.NEWLINE, "\\n", line, col);
            atLineStart = true;
        }
        while (indentStack.size() > 1) {
            indentStack.pop();
            add(PythonToken.Type.DEDENT, "", line, col);
        }
        add(PythonToken.Type.EOF, "", line, col);
        return tokens;
    }

    // ---- line-start indentation handling; returns true if the line was blank/comment-only ----
    private boolean handleLineStart() {
        int startLine = line;
        int startCol = col;
        int indent = 0, alternate = 0;
        // count leading whitespace (space=1, tab → next multiple of 8)
        while (pos < n) {
            char c = peek();
            if (c == ' ') { indent++; alternate++; advance(); }
            else if (c == '\t') { indent += 8 - (indent % 8); alternate++; advance(); }
            else if (c == '\f') { indent = alternate = 0; advance(); }
            else break;
        }
        // blank line or comment-only line → skip, emit nothing, stay atLineStart
        if (pos >= n || isNewline(peek()) || peek() == '#') {
            skipComment();
            if (pos < n) advanceOverNewline();
            return true;
        }
        // emit INDENT / DEDENT(s)
        Indent top = indentStack.peek();
        if (indent > top.width()) {
            if (alternate <= top.alternate()) throw errorAt(startLine, startCol, "inconsistent tabs and spaces");
            indentStack.push(new Indent(indent, alternate));
            add(PythonToken.Type.INDENT, "", startLine, startCol);
        } else if (indent < top.width()) {
            while (indentStack.size() > 1 && indentStack.peek().width() > indent) {
                indentStack.pop();
                add(PythonToken.Type.DEDENT, "", startLine, startCol);
            }
            if (indentStack.peek().width() != indent) {
                throw errorAt(startLine, startCol, "inconsistent indentation (dedent to unknown level)");
            }
        }
        if (indentStack.peek().alternate() != alternate) {
            throw errorAt(startLine, startCol, "inconsistent tabs and spaces");
        }
        atLineStart = false;
        return false;
    }

    private static boolean isNewline(char c) {
        return c == '\n' || c == '\r';
    }

    private void skipComment() {
        while (pos < n && !isNewline(peek())) advance();
    }

    private void consumeNewline() {
        int startLine = line, startCol = col;
        advanceOverNewline();
        if (parenDepth == 0) {
            add(PythonToken.Type.NEWLINE, "\\n", startLine, startCol);
            atLineStart = true;
        }
    }

    private void advanceOverNewline() {
        if (src.charAt(pos++) == '\r' && pos < n && peek() == '\n') pos++;
        line++;
        col = 1;
    }

    private int numberRadix() {
        if (peek() != '0' || pos + 1 >= n) return 10;
        return switch (peek(1)) {
            case 'x', 'X' -> 16;
            case 'b', 'B' -> 2;
            case 'o', 'O' -> 8;
            default -> 10;
        };
    }

    private void lexNumber() {
        int startCol = col;
        int radix = numberRadix();
        if (radix != 10) {
            advanceN(2);
            if (pos < n && peek() == '_') advance();
        }
        int begin = pos;
        if (radix != 10 || peek() != '.') scanDigits(radix, startCol);
        boolean fractional = radix == 10 && pos < n && peek() == '.';
        if (fractional) {
            advance();
            if (pos < n && isDigit(peek())) scanDigits(10, startCol);
        }
        boolean exponent = radix == 10 && pos < n && (peek() == 'e' || peek() == 'E');
        if (exponent) {
            advance();
            if (pos < n && (peek() == '+' || peek() == '-')) advance();
            scanDigits(10, startCol);
        }
        if (pos < n && isIdPart(peek())) throw errorAt(line, startCol, "invalid numeric literal");

        String text = slice(begin).replace("_", "");
        if (fractional || exponent) {
            add(PythonToken.Type.FLOAT, text, line, startCol);
            return;
        }
        if (text.length() > 16384) throw errorAt(line, startCol, "integer literal is too long");
        var value = new java.math.BigInteger(text, radix);
        if (radix == 10 && text.startsWith("0") && value.signum() != 0) {
            throw errorAt(line, startCol, "leading zeros in decimal integer literal");
        }
        add(PythonToken.Type.INT, value.toString(), line, startCol);
    }

    private void scanDigits(int radix, int startCol) {
        while (true) {
            int group = pos;
            while (pos < n && isDigit(peek(), radix)) advance();
            if (pos == group) throw errorAt(line, startCol, "invalid numeric literal");
            if (pos >= n || peek() != '_') return;
            advance();
        }
    }

    private static boolean isDigit(char c, int radix) {
        return c < 128 && Character.digit(c, radix) >= 0;
    }

    private void lexNameOrStringPrefix() {
        int startLine = line, startCol = col;
        int begin = pos;
        while (pos < n && isIdPart(src.codePointAt(pos))) advanceN(Character.charCount(src.codePointAt(pos)));
        String name = java.text.Normalizer.normalize(slice(begin), java.text.Normalizer.Form.NFKC);
        if (pos < n && (peek() == '"' || peek() == '\'')) {
            switch (name.toLowerCase(Locale.ROOT)) {
                case "r" -> { lexString(true, false); return; }
                case "u" -> { lexString(false, false); return; }
                case "f" -> { lexString(false, true); return; }
                case "rf", "fr" -> { lexString(true, true); return; }
            }
        }
        add(PythonToken.Type.NAME, name, startLine, startCol);
    }

    /// Reads a string from its opening quote, after any prefix.
    private void lexString(boolean raw, boolean formatted) {
        int startLine = line, startCol = col;
        char quote = peek();
        boolean triple = pos + 2 < n && src.charAt(pos + 1) == quote && src.charAt(pos + 2) == quote;
        int quoteLen = triple ? 3 : 1;
        for (int i = 0; i < quoteLen; i++) advance();
        var content = formatted ? new PythonToken.ContentMap(source, pos) : null;
        StringBuilder sb = new StringBuilder();
        while (true) {
            if (pos >= n) throw errorAt(startLine, startCol, "unterminated string");
            char c = peek();
            if (triple) {
                if (c == quote && pos + 2 < n && src.charAt(pos + 1) == quote && src.charAt(pos + 2) == quote) {
                    advance(); advance(); advance();
                    break;
                }
            } else {
                if (c == quote) { advance(); break; }
            }
            if (isNewline(c)) {
                if (!triple) throw errorAt(line, col, "unterminated string (single-line strings must close on the same line)");
                sb.append('\n');
                advanceOverNewline();
                if (formatted) content.resume(sb.length(), pos);
                continue;
            }
            if (formatted && c == '{') {
                if (pos + 1 < n && peek(1) == '{') {
                    sb.append("{{");
                    advanceN(2);
                    continue;
                }
                int end = FStringParser.fieldEnd(src, pos);
                if (end < 0) throw errorAt(line, col, "unclosed '{' in f-string interpolation");
                while (pos < end) {
                    sb.append(isNewline(peek()) ? '\n' : peek());
                    advance();
                    content.resume(sb.length(), pos);
                }
                continue;
            }
            if (c == '\\') {
                readEscape(sb, raw, formatted);
                if (formatted) content.resume(sb.length(), pos);
                continue;
            }
            sb.append(c);
            advance();
        }
        Position start = source.at(tokenStart);
        tokens.add(new PythonToken(formatted ? PythonToken.Type.FSTRING : PythonToken.Type.STRING, sb.toString(),
                start.line() + 1, start.column() + 1, tokenStart, pos, content));
    }

    private void readEscape(StringBuilder sb, boolean raw, boolean formatted) {
        int slashCol = col;
        advance();
        if (pos >= n) throw errorAt(line, slashCol, "unterminated escape");
        char e = peek();
        if (formatted && (e == '{' || e == '}')) {
            sb.append('\\');
            return;
        }
        if (isNewline(e)) {
            advanceOverNewline();
            if (raw) sb.append('\\').append('\n');
            return;
        }
        advance();
        if (raw) {
            sb.append('\\').append(e);
            return;
        }
        switch (e) {
            case 'n' -> sb.append('\n');
            case 't' -> sb.append('\t');
            case 'r' -> sb.append('\r');
            case '\\', '\'', '"' -> sb.append(e);
            case 'a' -> sb.append('\u0007');
            case 'b' -> sb.append('\b');
            case 'f' -> sb.append('\f');
            case 'v' -> sb.append('\u000B');
            case 'N' -> {
                if (pos >= n || peek() != '{') throw errorAt(line, slashCol, "expected a Unicode name in braces");
                advance();
                int name = pos;
                while (pos < n && peek() != '}' && peek() != '\n' && peek() != '\r') advance();
                if (pos >= n || peek() != '}') throw errorAt(line, slashCol, "unterminated Unicode name");
                try {
                    sb.appendCodePoint(Character.codePointOf(slice(name)));
                } catch (IllegalArgumentException unknown) {
                    throw errorAt(line, slashCol, "unknown Unicode name");
                }
                advance();
            }
            case 'x', 'u', 'U' -> {
                int count = e == 'x' ? 2 : e == 'u' ? 4 : 8;
                long value = 0;
                for (int i = 0; i < count; i++) {
                    if (pos >= n || !isDigit(peek(), 16)) throw errorAt(line, slashCol, "invalid \\" + e + " escape");
                    value = value * 16 + Character.digit(peek(), 16);
                    advance();
                }
                if (value > Character.MAX_CODE_POINT) throw errorAt(line, slashCol, "Unicode escape out of range");
                appendEscapedCodePoint(sb, (int) value, formatted);
            }
            case '0', '1', '2', '3', '4', '5', '6', '7' -> {
                int value = e - '0';
                for (int i = 1; i < 3 && pos < n && isDigit(peek(), 8); i++) {
                    value = value * 8 + (peek() - '0');
                    advance();
                }
                appendEscapedCodePoint(sb, value, formatted);
            }
            default -> sb.append('\\').append(e);
        }
    }

    /// A brace decoded from a character escape belongs to the text, not an interpolation.
    private static void appendEscapedCodePoint(StringBuilder sb, int value, boolean formatted) {
        if (formatted && (value == '{' || value == '}')) sb.appendCodePoint(value);
        sb.appendCodePoint(value);
    }

    private void lexOperator() {
        int startLine = line, startCol = col;
        String three = pos + 2 < n + 1 ? safeSlice(3) : "";
        String two = pos + 1 < n + 1 ? safeSlice(2) : "";
        if (OP3.contains(three)) { advanceN(3); add(PythonToken.Type.OP, three, startLine, startCol); return; }
        if (OP2.contains(two)) { advanceN(2); add(PythonToken.Type.OP, two, startLine, startCol); return; }
        char c = peek();
        if (SINGLE_OPS.indexOf(c) >= 0) {
            advance();
            add(PythonToken.Type.OP, String.valueOf(c), startLine, startCol);
            if (c == '(' || c == '[' || c == '{') parenDepth++;
            else if (c == ')' || c == ']' || c == '}') { if (parenDepth > 0) parenDepth--; }
            return;
        }
        throw errorAt(line, col, "unexpected character '" + c + "'");
    }

    // ---- primitives ----
    private char peek() { return src.charAt(pos); }
    private char peek(int off) { return src.charAt(pos + off); }
    private void advance() {
        if (isNewline(peek())) advanceOverNewline();
        else { pos++; col++; }
    }
    private void advanceN(int k) { for (int i = 0; i < k; i++) advance(); }
    private String slice(int begin) { return src.substring(begin, pos); }
    private String safeSlice(int len) { return pos + len <= n ? src.substring(pos, pos + len) : ""; }
    private void add(PythonToken.Type t, String text, int l, int c) {
        tokens.add(new PythonToken(t, text, l, c, tokenStart, pos, null));
    }
    private static boolean isDigit(char c) { return c >= '0' && c <= '9'; }
    private static boolean isIdStart(int c) { return c == '_' || Character.isUnicodeIdentifierStart(c); }
    private static boolean isIdPart(int c) {
        return Character.isUnicodeIdentifierPart(c) && !Character.isIdentifierIgnorable(c);
    }

    private IllegalArgumentException error(String msg) { return errorAt(line, col, msg); }

    /// Retains the original source coordinates for preparation diagnostics.
    private static IllegalArgumentException errorAt(int l, int c, String msg) {
        return new NekoCompileException("python lex error at line " + l + ", col " + c + ": " + msg, l, c);
    }

    // operator tables
    private static final Set<String> OP3 = Set.of("**=", "//=", ">>=", "<<=");
    private static final Set<String> OP2 = Set.of(
            "**", "//", "<<", ">>", "<=", ">=", "==", "!=", "+=", "-=", "*=", "/=", "%=", "@=",
            "->", "&=", "|=", "^=", ":=");
    private static final String SINGLE_OPS = "+-*/%@=<>!&|^~()[]{},:.;";
}
