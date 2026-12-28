package com.tkisor.nekojs.core.module.esm;

import com.tkisor.nekojs.core.compiler.NekoSourceLexerBase;

import java.nio.file.Path;

public record NekoEsmDiagnostic(
        Path file,
        NekoEsmSpan span,
        int line,
        int column,
        String message
) {
    public static NekoEsmDiagnostic fromSource(Path file, String source, NekoEsmSpan span, String message) {
        int[] location = NekoSourceLexerBase.lineColumn(source == null ? "" : source, span == null ? 0 : span.start());
        return new NekoEsmDiagnostic(file, span, location[0], location[1], message);
    }

    @Override
    public String toString() {
        return message + location();
    }

    private String location() {
        if (file == null || line <= 0 || column <= 0) {
            return "";
        }
        return " at " + file + ":" + line + ":" + column;
    }
}
