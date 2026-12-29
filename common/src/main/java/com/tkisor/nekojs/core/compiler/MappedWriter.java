package com.tkisor.nekojs.core.compiler;

import com.tkisor.nekojs.api.compiler.ScriptCompileResult;
import com.tkisor.nekojs.core.compiler.source.SourceText;

import java.util.List;

/// Streams generated text and flat v3 segments together. Synthetic regions deliberately have no origin.
public final class MappedWriter {
    private final SourceText source;
    private final StringBuilder code;
    private final StringBuilder mappings;
    private int column;
    private int previousColumn = -1;
    private int originalLine;
    private int originalColumn;
    private boolean mapped;
    private int previousOrigin = -1;

    public MappedWriter(SourceText source) {
        this.source = source;
        int capacity = Math.min(1 << 20, source.text().length());
        code = new StringBuilder(capacity + 128);
        mappings = new StringBuilder(capacity + 32);
    }

    public ScriptCompileResult finish(List<ScriptCompileResult.Finding> findings) {
        return finish(findings, false);
    }

    public ScriptCompileResult finish(List<ScriptCompileResult.Finding> findings, boolean esModule) {
        return new ScriptCompileResult(code.toString(),
                NekoSourceMapBuilder.buildV3Json(source.name(), source.text(), mappings.toString(), false), findings, esModule);
    }

    public void synthetic(String text) {
        append(text, 0, text.length(), -1, false);
    }

    public void anchored(String text, int offset) {
        append(text, 0, text.length(), offset, false);
    }

    public void copy(int start, int end) {
        append(source.text(), start, end, start, true);
    }

    /// A separator keeps adjacent tokens separate after erasure and preserves physical line breaks.
    public void erase(int start, int end) {
        String text = source.text();
        int run = start;
        for (int i = start; i < end; i++) {
            if (!SourceText.lineBreak(text.charAt(i))) continue;
            if (run < i) synthetic(" ".repeat(i - run));
            int next = i + 1;
            if (text.charAt(i) == '\r' && next < end && text.charAt(next) == '\n') next++;
            copy(i, next);
            run = next;
            i = next - 1;
        }
        if (run < end) synthetic(" ".repeat(end - run));
    }

    private void append(String text, int start, int end, int origin, boolean exact) {
        if (start == end) return;
        code.append(text, start, end);
        boolean word = false;
        for (int i = start; i < end; i++) {
            char c = text.charAt(i);
            if (SourceText.lineBreak(c)) {
                if (c == '\r' && i + 1 < end && text.charAt(i + 1) == '\n') i++;
                column = 0;
                previousColumn = -1;
                previousOrigin = -1;
                mappings.append(';');
                mapped = word = false;
                continue;
            }
            boolean nextWord = exact && (Character.isJavaIdentifierPart(c) || Character.isSurrogate(c));
            if (i == start || column == 0 || exact && !Character.isWhitespace(c) && !(word && nextWord)) {
                mark(exact ? i : origin);
            }
            word = nextWord;
            column++;
        }
    }

    private void mark(int origin) {
        if (origin == previousOrigin || origin < 0 && !mapped) return;
        previousOrigin = origin;
        if (previousColumn >= 0) mappings.append(',');
        else if (column > 0) mappings.append("A,");
        SourceMapVlq.encode(mappings, column - Math.max(previousColumn, 0));
        previousColumn = column;
        mapped = origin >= 0;
        if (!mapped) return;
        var position = source.at(origin);
        SourceMapVlq.encode(mappings, 0);
        SourceMapVlq.encode(mappings, position.line() - originalLine);
        SourceMapVlq.encode(mappings, position.column() - originalColumn);
        originalLine = position.line();
        originalColumn = position.column();
    }
}
