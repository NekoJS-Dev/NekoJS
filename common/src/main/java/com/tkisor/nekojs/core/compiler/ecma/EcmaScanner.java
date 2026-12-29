package com.tkisor.nekojs.core.compiler.ecma;

import com.tkisor.nekojs.api.compiler.NekoCompileException;
import com.tkisor.nekojs.core.compiler.source.SourceText;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

/// Lazy token cursor. The parser enters regular expressions, template segments and JSX explicitly.
/// The next token depends only on the current raw offset, so an offset is a complete checkpoint.
final class EcmaScanner {
    enum Kind { NAME, STRING, NUMBER, PUNCT, END }
    record Token(Kind kind, String text, int start, int end, boolean newline) {
        boolean is(String s) { return text.equals(s); }
        boolean name() { return kind == Kind.NAME; }
        boolean string() { return kind == Kind.STRING; }
    }

    private static final Set<String> PAIRS = Set.of("==", "!=", "<=", ">=", "++", "--", "&&", "||",
            "??", "?.", "=>", "**", "<<", ">>", "+=", "-=", "*=", "/=", "%=", "^=", "|=", "&=");
    private static final Set<String> TRIPLES = Set.of("===", "!==", ">>>", "...", "**=", "&&=", "||=",
            "??=", "<<=", ">>=");

    final SourceText source;
    final String text;
    private int cursor;
    private int remaining;
    private Token lookahead;
    private Token following;
    private Map<Integer, String> documentation;

    EcmaScanner(SourceText source) {
        this.source = source;
        this.text = source.text();
        this.remaining = (int) Math.min(Integer.MAX_VALUE, 4096L + 48L * text.length());
    }

    int pos() { return cursor; }
    void retainDocumentation() { documentation = new HashMap<>(); }
    String documentation(int start) { return documentation.get(start); }
    int start() { return peek().start; }
    void reset(int offset) {
        cursor = offset;
        lookahead = null;
        following = null;
    }

    Token peek() {
        if (lookahead == null) lookahead = scan(cursor);
        return lookahead;
    }

    Token next() {
        if (following == null) following = scan(peek().end);
        return following;
    }

    boolean is(String value) { return peek().is(value); }
    boolean done() { return peek().kind == Kind.END; }
    Token take() {
        Token t = peek();
        if (t.kind == Kind.END) throw error("Unexpected end of input");
        if (t.is("@")) throw error("Unsupported decorator");
        cursor = t.end;
        lookahead = following;
        following = null;
        return t;
    }

    boolean eat(String value) {
        if (!is(value)) return false;
        take();
        return true;
    }

    Token require(String value) {
        if (!is(value)) throw error("Expected '" + value + "'");
        return take();
    }

    Token name() {
        if (!peek().name()) throw error("Expected an identifier");
        return take();
    }

    void closeAngle() {
        if (ch(start()) != '>') throw error("Expected '>' to close type arguments");
        reset(start() + 1);
    }

    NekoCompileException error(String detail) {
        if (is("@")) {
            var p = source.at(start());
            detail = "Unsupported decorator at " + (p.line() + 1) + ":" + (p.column() + 1) + ".";
        }
        return source.error(start(), detail);
    }

    char ch(int i) { return i < text.length() ? text.charAt(i) : '\0'; }
    static boolean wordStart(int c) {
        return c == '_' || c == '$' || Character.isUnicodeIdentifierStart(c);
    }
    static boolean wordPart(int c) {
        return c == '$' || c == '_' || c == 0x200C || c == 0x200D
                || Character.isUnicodeIdentifierPart(c) && !Character.isIdentifierIgnorable(c);
    }

    private record Trivia(int end, boolean newline) {}

    void skipTrivia() {
        reset(trivia(cursor).end);
    }

    void leadingBlockComments(BiConsumer<Integer, Integer> visitor) {
        trivia(0, visitor);
    }

    private Trivia trivia(int offset) {
        return trivia(offset, null);
    }

    private Trivia trivia(int offset, BiConsumer<Integer, Integer> visitor) {
        int i = offset;
        boolean newline = false;
        String comment = null;
        while (i < text.length()) {
            char c = ch(i);
            if (SourceText.lineBreak(c)) { newline = true; i++; }
            else if (c == '\ufeff' || Character.isWhitespace(c) || Character.isSpaceChar(c)) i++;
            else if (text.startsWith("//", i) || i == 0 && text.startsWith("#!", i)) {
                comment = null;
                while (i < text.length() && !SourceText.lineBreak(ch(i))) i++;
            } else if (text.startsWith("/*", i)) {
                int start = i;
                i += 2;
                while (i < text.length() && !text.startsWith("*/", i)) newline |= SourceText.lineBreak(ch(i++));
                if (i == text.length()) throw source.error(start, "Unterminated block comment");
                if (visitor != null) visitor.accept(start + 2, i);
                if (documentation != null) {
                    comment = i > start + 3 && text.startsWith("/**", start) ? text.substring(start + 3, i) : null;
                }
                i += 2;
            } else break;
        }
        if (comment != null) documentation.put(i, comment);
        return new Trivia(i, newline);
    }

    private Token scan(int offset) {
        if (--remaining < 0) throw source.error(offset, "Parser work limit exceeded");
        Trivia before = trivia(offset);
        int i = before.end;
        boolean newline = before.newline;
        if (i == text.length()) return new Token(Kind.END, "", i, i, newline);
        int begin = i;
        char c = ch(i);
        Kind kind;
        if (wordStart(text.codePointAt(i)) || c == '\\') {
            kind = Kind.NAME;
            StringBuilder decoded = null;
            while (i < text.length()) {
                int cp = text.codePointAt(i);
                if (cp == '\\') {
                    if (decoded == null) decoded = new StringBuilder(text.substring(begin, i));
                    int escape = i++;
                    if (ch(i++) != 'u') throw source.error(escape, "Invalid identifier escape");
                    boolean braced = ch(i) == '{';
                    if (braced) i++;
                    int end = braced ? text.indexOf('}', i) : i + 4;
                    try {
                        if (end < i || end > text.length()) throw new NumberFormatException();
                        cp = Integer.parseInt(text, i, end, 16);
                        if (!(escape == begin ? wordStart(cp) : wordPart(cp))) throw new NumberFormatException();
                    } catch (NumberFormatException invalid) {
                        throw source.error(escape, "Invalid Unicode identifier escape");
                    }
                    i = braced ? end + 1 : end;
                } else if (wordPart(cp)) i += Character.charCount(cp);
                else break;
                if (decoded != null) decoded.appendCodePoint(cp);
            }
            if (decoded != null) return new Token(kind, decoded.toString(), begin, i, newline);
        } else if (c == '\'' || c == '"') {
            kind = Kind.STRING;
            i++;
            while (i < text.length() && ch(i) != c) {
                char value = ch(i++);
                if (value == '\n' || value == '\r') throw source.error(begin, "Unterminated string");
                if (value == '\\') {
                    if (ch(i) == '\r' && ch(i + 1) == '\n') i++;
                    i++;
                }
            }
            if (i >= text.length()) throw source.error(begin, "Unterminated string");
            i++;
        } else if (digit(c) || c == '.' && digit(ch(i + 1))) {
            kind = Kind.NUMBER;
            i = number(i);
        } else {
            kind = Kind.PUNCT;
            if (text.startsWith(">>>=", i)) i += 4;
            else if (i + 3 <= text.length() && TRIPLES.contains(text.substring(i, i + 3))) i += 3;
            else if (i + 2 <= text.length() && PAIRS.contains(text.substring(i, i + 2))
                    && !(c == '?' && ch(i + 1) == '.' && digit(ch(i + 2)))) i += 2;
            else i++;
        }
        return new Token(kind, text.substring(begin, i), begin, i, newline);
    }

    private static boolean digit(char c) { return c >= '0' && c <= '9'; }

    private int number(int start) {
        int radix = ch(start) != '0' ? 10 : switch (ch(start + 1)) {
            case 'x', 'X' -> 16;
            case 'b', 'B' -> 2;
            case 'o', 'O' -> 8;
            default -> 10;
        };
        int i = start;
        boolean integer = true;
        if (radix != 10) i = digits(start, i + 2, radix);
        else {
            if (ch(i) == '0' && (digit(ch(i + 1)) || ch(i + 1) == '_')) throw badNumber(start, i + 1);
            if (ch(i) != '.') i = digits(start, i, 10);
            if (ch(i) == '.') {
                integer = false;
                i++;
                if (digit(ch(i))) i = digits(start, i, 10);
            }
            if (ch(i) == 'e' || ch(i) == 'E') {
                integer = false;
                i++;
                if (ch(i) == '+' || ch(i) == '-') i++;
                i = digits(start, i, 10);
            }
        }
        if (integer && ch(i) == 'n') i++;
        if (i < text.length() && wordPart(text.codePointAt(i))) throw badNumber(start, i);
        return i;
    }

    private int digits(int start, int i, int radix) {
        int first = i;
        while (i < text.length()) {
            if (ch(i) == '_') {
                if (i == first || Character.digit(ch(i + 1), radix) < 0) throw badNumber(start, i);
            } else if (ch(i) > 127 || Character.digit(ch(i), radix) < 0) break;
            i++;
        }
        if (first == i) throw badNumber(start, i);
        return i;
    }

    private NekoCompileException badNumber(int start, int end) {
        while (end < text.length() && wordPart(ch(end))) end++;
        return source.error(start, "Invalid numeric literal " + text.substring(start, Math.min(end, start + 64)));
    }

    void regexp() {
        int begin = start();
        boolean inClass = false;
        for (int i = begin + 1; i < text.length(); i++) {
            char c = ch(i);
            if (SourceText.lineBreak(c)) break;
            if (c == '\\') {
                if (SourceText.lineBreak(ch(++i))) break;
            } else if (c == '[') inClass = true;
            else if (c == ']') inClass = false;
            else if (c == '/' && !inClass) {
                i++;
                while (i < text.length() && wordPart(ch(i))) i++;
                reset(i);
                return;
            }
        }
        throw source.error(begin, "Unterminated regular expression");
    }

    /// True when the next production is an interpolation, false at the terminal backtick.
    boolean templateSegment() {
        for (int i = cursor; i < text.length(); i++) {
            char c = ch(i);
            if (c == '\\') i++;
            else if (c == '`') { reset(i + 1); return false; }
            else if (c == '$' && ch(i + 1) == '{') { reset(i + 2); return true; }
        }
        throw source.error(cursor, "Unterminated template literal");
    }
}
