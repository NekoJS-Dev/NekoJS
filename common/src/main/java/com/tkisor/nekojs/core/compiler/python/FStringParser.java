package com.tkisor.nekojs.core.compiler.python;

import com.tkisor.nekojs.api.compiler.NekoCompileException;
import com.tkisor.nekojs.core.compiler.python.ast.PythonNode;

import java.util.ArrayList;
import java.util.List;

/// Splits decoded string content into literal text and complete replacement fields.
record FStringParser(String raw, PythonToken.ContentMap content, PythonOrigins origins, PythonParser enclosing) {
    /// An interpolation is Python source. Its own strings and escapes are decoded only
    /// by the nested lexer, even when the inner and outer delimiters use the same quote.
    static int fieldEnd(String source, int open) {
        return fieldEnd(source, open, 0);
    }

    private static int fieldEnd(String source, int open, int nesting) {
        if (nesting > 64) return -1;
        int depth = 1;
        int grouped = 0;
        boolean spec = false;
        for (int i = open + 1; i < source.length();) {
            char c = source.charAt(i);
            if (!spec && (c == '\'' || c == '"')) {
                i = afterQuoted(source, i, nesting);
            } else if (!spec && c == '#') {
                while (i < source.length() && source.charAt(i) != '\n' && source.charAt(i) != '\r') i++;
            } else {
                i++;
                if (c == '(' || c == '[') grouped++;
                if (c == ')' || c == ']') grouped--;
                if (c == ':' && depth == 1 && grouped == 0) spec = true;
                if (c == '{') depth++;
                if (c == '}' && --depth == 0) return i;
            }
        }
        return -1;
    }

    private static int afterQuoted(String source, int at, int nesting) {
        int prefix = at;
        while (prefix > 0 && at - prefix < 2 && "frFR".indexOf(source.charAt(prefix - 1)) >= 0) prefix--;
        boolean formatted = (prefix == 0 || !Character.isUnicodeIdentifierPart(source.charAt(prefix - 1)))
                && source.substring(prefix, at).toLowerCase(java.util.Locale.ROOT).contains("f");
        char q = source.charAt(at);
        String triple = String.valueOf(q).repeat(3);
        boolean multiline = source.startsWith(triple, at);
        for (int i = at + (multiline ? 3 : 1); i < source.length(); i++) {
            if (formatted && source.charAt(i) == '{') {
                if (source.startsWith("{{", i)) i++;
                else {
                    int end = fieldEnd(source, i, nesting + 1);
                    if (end < 0) return source.length();
                    i = end - 1;
                }
            } else if (source.charAt(i) == '\\' && !source.startsWith("\\{", i)) i++;
            else if (source.charAt(i) == q && (!multiline || source.startsWith(triple, i))) {
                return i + (multiline ? 3 : 1);
            }
        }
        return source.length();
    }

    PythonNode.FString parse() {
        List<PythonNode> parts = new ArrayList<>();
        StringBuilder lit = new StringBuilder();
        int i = 0;
        int len = raw.length();
        while (i < len) {
            char c = raw.charAt(i);
            if (c == '{' && i + 1 < len && raw.charAt(i + 1) == '{') { lit.append('{'); i += 2; continue; }
            if (c == '}' && i + 1 < len && raw.charAt(i + 1) == '}') { lit.append('}'); i += 2; continue; }
            if (c == '}') throw errorAt(i, "single '}' in f-string");
            if (c == '{') {
                flush(parts, lit);
                i++; // skip '{'
                int braceDepth = 1;
                int subDepth = 0;
                int start = i;
                // read the expression until depth-0 '}', or ':'/'!' (format/conversion) at braceDepth 1 and subDepth 0,
                // skipping over quoted string literals so a ':' or '}' inside one doesn't terminate.
                while (i < len) {
                    char ch = raw.charAt(i);
                    if (ch == '#') {
                        while (i < len && raw.charAt(i) != '\n') i++;
                        continue;
                    }
                    if (ch == '\'' || ch == '"') {
                        i = afterQuoted(raw, i, 0);
                        continue;
                    }
                    if (ch == '{') { braceDepth++; i++; }
                    else if (ch == '}') { braceDepth--; if (braceDepth == 0) break; i++; }
                    else if (ch == '(' || ch == '[') { subDepth++; i++; }
                    else if (ch == ')' || ch == ']') { if (subDepth > 0) subDepth--; i++; }
                    else if (ch == ':' && braceDepth == 1 && subDepth == 0) break;
                    else if (ch == '!' && braceDepth == 1 && subDepth == 0
                            && (i + 1 == len || raw.charAt(i + 1) != '=')) break;
                    else i++;
                }
                String exprText = raw.substring(start, i);
                String trimmed = exprText.stripTrailing();
                boolean debug = trimmed.endsWith("=") && !trimmed.endsWith("==") && !trimmed.endsWith("!=")
                        && !trimmed.endsWith("<=") && !trimmed.endsWith(">=");
                if (debug) {
                    parts.add(new PythonNode.StrLit(exprText));
                    exprText = trimmed.substring(0, trimmed.length() - 1);
                }
                String conv = null;
                PythonNode spec = null;
                if (i < len && raw.charAt(i) == '!') {
                    int conversion = ++i;
                    if (i == len || "rsa".indexOf(raw.charAt(i)) < 0) {
                        throw errorAt(i, "expected f-string conversion 'r', 's' or 'a'");
                    }
                    conv = String.valueOf(raw.charAt(i++));
                    while (i < len && Character.isWhitespace(raw.charAt(i))) i++;
                    if (i < len && raw.charAt(i) != '}' && raw.charAt(i) != ':') {
                        throw errorAt(conversion, "invalid f-string conversion");
                    }
                }
                if (i < len && raw.charAt(i) == ':') {
                    int specStart = ++i;
                    var fields = new ArrayList<PythonNode>();
                    while (i < len && raw.charAt(i) != '}') {
                        if (raw.charAt(i) != '{') { i++; continue; }
                        if (specStart < i) fields.add(new PythonNode.StrLit(raw.substring(specStart, i)));
                        int end = fieldEnd(raw, i);
                        if (end < 0) throw errorAt(i, "unclosed replacement field");
                        fields.add(parseInterpolation(raw.substring(i + 1, end - 1), i + 1));
                        specStart = i = end;
                    }
                    var tail = new PythonNode.StrLit(raw.substring(specStart, i));
                    if (fields.isEmpty()) spec = tail;
                    else {
                        fields.add(tail);
                        spec = new PythonNode.FString(fields);
                    }
                }
                if (debug && conv == null && spec == null) conv = "r";
                if (i == len) throw errorAt(start - 1, "unclosed '{' in interpolation");
                i++;
                PythonNode expr = parseInterpolation(exprText, start);
                parts.add((spec != null || conv != null)
                        ? new PythonNode.Formatted(expr, spec, conv)
                        : expr);
                continue;
            }
            lit.append(c);
            i++;
        }
        flush(parts, lit);
        return new PythonNode.FString(parts);
    }

    private static void flush(List<PythonNode> parts, StringBuilder lit) {
        if (!lit.isEmpty()) {
            parts.add(new PythonNode.StrLit(lit.toString()));
            lit.setLength(0);
        }
    }

    private PythonNode parseInterpolation(String text, int offset) {
        if (text.isBlank()) throw errorAt(offset, "empty '{}' interpolation");
        try {
            return enclosing.interpolation(text, origins.interpolation(content, offset));
        } catch (NekoCompileException e) {
            String message = e.getMessage();
            String suffix = " error at line " + e.line() + ", col " + e.column() + ": ";
            if (message.startsWith("python parse" + suffix) || message.startsWith("python lex" + suffix)) {
                message = message.substring(message.indexOf(suffix) + suffix.length());
            }
            throw errorAt(offset, e.line(), e.column(), message);
        }
    }

    private NekoCompileException errorAt(int offset, String message) {
        return errorAt(offset, 1, 1, message);
    }

    private NekoCompileException errorAt(int offset, int innerLine, int innerCol, String message) {
        int decoded = offset;
        for (int i = 1; i < innerLine; i++) {
            int newline = raw.indexOf('\n', decoded);
            if (newline < 0) break;
            decoded = newline + 1;
        }
        var position = content.at(Math.min(raw.length(), decoded + innerCol - 1));
        int line = position.line() + 1;
        int col = position.column() + 1;
        return new NekoCompileException("python parse error at line " + line + ", col " + col
                + " (in f-string interpolation): " + message, line, col);
    }
}
