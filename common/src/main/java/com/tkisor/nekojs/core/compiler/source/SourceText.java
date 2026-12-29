package com.tkisor.nekojs.core.compiler.source;

import com.tkisor.nekojs.api.compiler.NekoCompileException;
import com.tkisor.nekojs.api.compiler.ScriptCompileResult.Position;

import java.nio.file.Path;
import java.util.Arrays;

/// Offsets and columns count UTF-16 code units, independently of the guest language's string model.
public final class SourceText {
    private final Path path;
    private final String text;
    private final int[] lines;

    public SourceText(Path path, String text, boolean python) {
        this.path = path == null ? Path.of("unknown") : path;
        this.text = text == null ? "" : text;
        lines = lineStarts(this.text, python);
    }

    public String text() { return text; }
    public String name() { return path.normalize().toString().replace('\\', '/'); }

    public static boolean lineBreak(char c) {
        return c == '\r' || c == '\n' || c == '\u2028' || c == '\u2029';
    }

    public static int[] lineStarts(String text, boolean python) {
        int[] buffer = new int[32];
        int count = 1;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (!lineBreak(c) || python && c > '\r') continue;
            if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') i++;
            if (count == buffer.length) buffer = Arrays.copyOf(buffer, count * 2);
            buffer[count++] = i + 1;
        }
        return Arrays.copyOf(buffer, count);
    }

    public Position at(int offset) {
        if (offset < 0 || offset > text.length()) throw new IndexOutOfBoundsException(offset);
        int index = Arrays.binarySearch(lines, offset);
        int line = index < 0 ? -index - 2 : index;
        return new Position(line, offset - lines[line], offset);
    }

    public int offset(int line, int column) {
        return line >= lines.length ? text.length() : Math.min(text.length(), lines[line] + column);
    }

    public NekoCompileException error(int offset, String detail) {
        return error(offset, "NEKO-1033", detail);
    }

    public NekoCompileException error(int offset, String code, String detail) {
        Position p = at(offset);
        return new NekoCompileException("[" + code + "] " + name() + ":" + (p.line() + 1) + ":" + (p.column() + 1)
                + ": " + detail, p.line() + 1, p.column() + 1);
    }
}
