package com.tkisor.nekojs.core.compiler.python;

import com.tkisor.nekojs.core.compiler.NekoCompileException;
import com.tkisor.nekojs.core.compiler.python.ast.PythonNode;

import java.util.ArrayList;
import java.util.List;

/**
 * Splits an f-string's raw inner text into literal ({@link PythonNode.StrLit}) and interpolation
 * (expression) parts, producing a {@link PythonNode.FString}. Each {@code {expr}} interpolation
 * is re-lexed+parsed as a Python expression via {@link PythonLexer}/{@link PythonParser}.
 *
 * <p>Format specs ({@code {x:.2f}}) and conversions ({@code {x!r}}) are captured and lowered to a
 * runtime {@code __nekoFmt(value, spec, conv)} call (see PythonEmitter); plain {@code {expr}}
 * interpolations emit the value directly. {@code {{}}}/{@code {}}} produce literal braces.
 */
final class FStringParser {

    private FStringParser() {}

    /// @param baseLine one-based source line of the f-string token
    /// @param baseCol one-based content column, which can be two columns early for triple quotes
    static PythonNode.FString parse(String raw, int baseLine, int baseCol) {
        List<PythonNode> parts = new ArrayList<>();
        StringBuilder lit = new StringBuilder();
        int i = 0;
        int len = raw.length();
        while (i < len) {
            char c = raw.charAt(i);
            if (c == '{' && i + 1 < len && raw.charAt(i + 1) == '{') { lit.append('{'); i += 2; continue; }
            if (c == '}' && i + 1 < len && raw.charAt(i + 1) == '}') { lit.append('}'); i += 2; continue; }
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
                    if (ch == '\'' || ch == '"') {
                        char q = ch;
                        i++;
                        while (i < len) {
                            char c2 = raw.charAt(i);
                            if (c2 == '\\' && i + 1 < len) { i += 2; continue; }
                            if (c2 == q) { i++; break; }
                            i++;
                        }
                        continue;
                    }
                    if (ch == '{') { braceDepth++; i++; }
                    else if (ch == '}') { braceDepth--; if (braceDepth == 0) break; i++; }
                    else if (ch == '(' || ch == '[') { subDepth++; i++; }
                    else if (ch == ')' || ch == ']') { if (subDepth > 0) subDepth--; i++; }
                    else if (ch == ':' && braceDepth == 1 && subDepth == 0) break;
                    else if (ch == '!' && braceDepth == 1 && subDepth == 0
                            && i + 1 < len
                            && (raw.charAt(i + 1) == 'r' || raw.charAt(i + 1) == 's' || raw.charAt(i + 1) == 'a')
                            && (i + 2 >= len || raw.charAt(i + 2) == '}' || raw.charAt(i + 2) == ':')) break;
                    else i++;
                }
                String exprText = raw.substring(start, i).trim();
                // optional conversion (!r / !s / !a) then optional format spec (:…) up to the '}'
                String conv = null;
                String spec = null;
                if (i < len && raw.charAt(i) == '!' && i + 1 < len
                        && (raw.charAt(i + 1) == 'r' || raw.charAt(i + 1) == 's' || raw.charAt(i + 1) == 'a')) {
                    conv = String.valueOf(raw.charAt(i + 1));
                    i += 2;
                }
                if (i < len && raw.charAt(i) == ':') {
                    int specStart = ++i;
                    while (i < len && raw.charAt(i) != '}') i++;   // spec is a literal (no nested fields in v1)
                    spec = raw.substring(specStart, i);
                }
                if (i >= len || raw.charAt(i) != '}') {
                    throw new NekoCompileException(
                            "python f-string: unclosed '{' in interpolation (line " + baseLine + ", col " + (baseCol + start - 1) + ")",
                            baseLine, baseCol + start - 1);
                }
                i++; // consume '}'
                PythonNode expr = parseInterpolation(exprText, baseLine, baseCol, start);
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

    /// Parses one expression and maps errors back to the f-string. Only the first line
    /// of the expression needs a column adjustment.
    ///
    /// @param offset zero-based position immediately after the opening brace in the f-string content
    private static PythonNode parseInterpolation(String exprText, int baseLine, int baseCol, int offset) {
        if (exprText.isEmpty()) {
            throw new NekoCompileException(
                    "python f-string: empty '{}' interpolation (line " + baseLine + ", col " + (baseCol + offset) + ")",
                    baseLine, baseCol + offset);
        }
        try {
            List<PythonToken> toks = new PythonLexer(exprText).tokenize();
            return new PythonParser(toks).parseTest();
        } catch (IllegalArgumentException e) {
            throw reposition(e, baseLine, baseCol, offset);
        }
    }

    private static IllegalArgumentException reposition(IllegalArgumentException e, int baseLine, int baseCol, int offset) {
        String msg = e.getMessage() == null ? "" : e.getMessage();
        int relLine = 1;
        int relCol = 1;
        String rest = msg;
        if (e instanceof NekoCompileException ce) {
            if (ce.line() > 0) relLine = ce.line();
            if (ce.column() > 0) relCol = ce.column();
            String parsePrefix = "python parse error at line " + relLine + ", col " + relCol + ": ";
            String lexPrefix = "python lex error at line " + relLine + ", col " + relCol + ": ";
            if (msg.startsWith(parsePrefix)) {
                rest = msg.substring(parsePrefix.length());
            } else if (msg.startsWith(lexPrefix)) {
                rest = msg.substring(lexPrefix.length());
            }
        }
        int line = baseLine + relLine - 1;
        int col = relLine == 1 ? baseCol + offset + relCol - 1 : relCol;
        return new NekoCompileException("python parse error at line " + line + ", col " + col
                + " (in f-string interpolation): " + rest, line, col);
    }
}
