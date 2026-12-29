package com.tkisor.nekojs.core.module.esm;

import com.tkisor.nekojs.core.compiler.NekoSourceLexerBase;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

public final class NekoEsmLexer {
    private final String source;
    private final int length;

    public NekoEsmLexer(String source) {
        this.source = source == null ? "" : source;
        this.length = this.source.length();
    }

    public List<NekoEsmToken> tokenize() {
        return tokenize(false);
    }

    /// Keep literal text opaque while exposing executable template substitutions
    /// as balanced groups, with offsets in the original source.
    public List<NekoEsmToken> expressions() {
        return tokenize(true);
    }

    private List<NekoEsmToken> tokenize(boolean expressions) {
        var substitutions = new ArrayDeque<Integer>();
        int braces = 0;
        List<NekoEsmToken> tokens = new ArrayList<>();
        int i = 0;
        while (i < length) {
            char c = source.charAt(i);
            if (i == 0 && source.startsWith("#!")) {
                i = skipLineComment(i + 2);
                continue;
            }
            if (expressions && c == '}' && !substitutions.isEmpty() && substitutions.peek() == braces) {
                substitutions.pop();
                tokens.add(token(NekoEsmTokenKind.PUNCTUATOR, i, i + 1, "}", null));
                i = templateText(tokens, substitutions, braces, i + 1, false);
                continue;
            }
            if (c == '{') braces++;
            if (c == '}') braces--;
            if (Character.isWhitespace(c)) {
                i++;
                continue;
            }
            if (c == '/') {
                if (peek(i + 1) == '/') {
                    i = skipLineComment(i + 2);
                    continue;
                }
                if (peek(i + 1) == '*') {
                    i = skipBlockComment(i + 2);
                    continue;
                }
                if (looksLikeRegexStart(tokens)) {
                    int end = skipRegex(i + 1);
                    tokens.add(token(NekoEsmTokenKind.REGEX, i, end, source.substring(i, end), null));
                    i = end;
                    continue;
                }
            }
            if (c == '\'' || c == '"') {
                int end = NekoSourceLexerBase.skipString(source, length, i, c);
                String raw = source.substring(i, end);
                String value = NekoSourceLexerBase.decodeString(raw);
                if (value == null) throw new IllegalArgumentException("Invalid string literal at offset " + i);
                tokens.add(token(NekoEsmTokenKind.STRING, i, end, raw, value));
                i = end;
                continue;
            }
            if (c == '`') {
                if (expressions) {
                    i = templateText(tokens, substitutions, braces, i, true);
                    continue;
                }
                int end = skipTemplate(i);
                tokens.add(token(NekoEsmTokenKind.TEMPLATE, i, end, source.substring(i, end), null));
                i = end;
                continue;
            }
            if (isIdentifierStart(c)) {
                int end = readIdentifierEnd(i + 1);
                tokens.add(token(NekoEsmTokenKind.IDENTIFIER, i, end, source.substring(i, end), source.substring(i, end)));
                i = end;
                continue;
            }
            if (expressions && (source.startsWith("=>", i) || source.startsWith("?.", i)
                    || source.startsWith("??", i) || NekoSourceLexerBase.isUpdateOperator(source, length, i))) {
                tokens.add(token(NekoEsmTokenKind.PUNCTUATOR, i, i + 2, source.substring(i, i + 2), null));
                i += 2;
                continue;
            }
            if (source.startsWith("...", i)) {
                tokens.add(token(NekoEsmTokenKind.PUNCTUATOR, i, i + 3, "...", null));
                i += 3;
                continue;
            }
            tokens.add(token(NekoEsmTokenKind.PUNCTUATOR, i, i + 1, String.valueOf(c), null));
            i++;
        }
        tokens.add(new NekoEsmToken(NekoEsmTokenKind.EOF, "<eof>", null, new NekoEsmSpan(length, length)));
        return List.copyOf(tokens);
    }

    private NekoEsmToken token(NekoEsmTokenKind kind, int start, int end, String text, String value) {
        return new NekoEsmToken(kind, text, value, new NekoEsmSpan(start, end));
    }

    private int templateText(List<NekoEsmToken> tokens, ArrayDeque<Integer> substitutions, int depth, int start, boolean opening) {
        int i = opening ? start + 1 : start;
        while (i < length) {
            char c = source.charAt(i++);
            if (c == '\\') i = Math.min(i + 1, length);
            else if (c == '`') break;
            else if (c == '$' && peek(i) == '{') {
                tokens.add(token(NekoEsmTokenKind.TEMPLATE, start, i, source.substring(start, i), null));
                tokens.add(token(NekoEsmTokenKind.PUNCTUATOR, i, i + 1, "{", null));
                substitutions.push(depth);
                return i + 1;
            }
        }
        if (start < i) tokens.add(token(NekoEsmTokenKind.TEMPLATE, start, i, source.substring(start, i), null));
        return i;
    }

    private int skipTemplate(int start) {
        return NekoSourceLexerBase.skipTemplate(source, length, start);
    }

    private int skipRegex(int start) {
        return NekoSourceLexerBase.skipRegex(source, length, start);
    }

    /// Uses the previous token rather than a single character to distinguish regex from division.
    private boolean looksLikeRegexStart(List<NekoEsmToken> tokens) {
        if (tokens.isEmpty()) return true;
        NekoEsmToken previous = tokens.get(tokens.size() - 1);
        if (previous.kind() == NekoEsmTokenKind.IDENTIFIER) {
            int state = tokens.size() > 1 && (tokens.get(tokens.size() - 2).text(".") || tokens.get(tokens.size() - 2).text("?."))
                    ? NekoSourceLexerBase.STATE_AFTER_DOT : NekoSourceLexerBase.STATE_REGEX_ALLOWED;
            return NekoSourceLexerBase.stateAfterIdentifier(source, previous.span().start(), previous.span().end(), state)
                    == NekoSourceLexerBase.STATE_REGEX_ALLOWED;
        }
        if (previous.kind() == NekoEsmTokenKind.STRING || previous.kind() == NekoEsmTokenKind.TEMPLATE || previous.kind() == NekoEsmTokenKind.REGEX) {
            return false;
        }
        String text = previous.text();
        return "=>".equals(text) || "...".equals(text) || "??".equals(text) || "(".equals(text) || "{".equals(text) || "[".equals(text) || "=".equals(text) || ":".equals(text) || ",".equals(text) || ";".equals(text) || "!".equals(text) || "&".equals(text) || "|".equals(text) || "?".equals(text) || "+".equals(text) || "-".equals(text) || "*".equals(text) || "~".equals(text) || "^".equals(text) || "<".equals(text) || ">".equals(text);
    }

    private int skipLineComment(int start) {
        return NekoSourceLexerBase.skipLineComment(source, length, start);
    }

    private int skipBlockComment(int start) {
        return NekoSourceLexerBase.skipBlockComment(source, length, start);
    }

    private char peek(int index) {
        return index >= 0 && index < length ? source.charAt(index) : '\0';
    }

    private int readIdentifierEnd(int start) {
        return NekoSourceLexerBase.readIdentifierEnd(source, length, start);
    }

    private static boolean isIdentifierStart(char c) {
        return NekoSourceLexerBase.isIdentifierStart(c);
    }

}