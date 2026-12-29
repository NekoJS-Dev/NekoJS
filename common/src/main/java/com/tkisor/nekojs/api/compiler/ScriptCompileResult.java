package com.tkisor.nekojs.api.compiler;

import java.util.List;
import java.util.Objects;

/// JavaScript, an optional v3 source map and non-blocking findings in the original source.
public record ScriptCompileResult(String code, String sourceMap, List<Finding> findings) {
    public ScriptCompileResult {
        Objects.requireNonNull(code, "code");
        findings = List.copyOf(findings);
    }

    public ScriptCompileResult(String code, String sourceMap) {
        this(code, sourceMap, List.of());
    }

    public static ScriptCompileResult codeOnly(String code) {
        return new ScriptCompileResult(code, null);
    }

    /// Zero-based line, UTF-16 column and UTF-16 offset into the authored source.
    public record Position(int line, int column, int offset) {
        public Position {
            if (line < 0 || column < 0 || offset < 0) throw new IllegalArgumentException("Invalid source position");
        }
    }

    /// Warnings are attributed to the selected frontend. A related declaration is optional.
    public record Finding(String code, String kind, Position position, Position declaration, String message) {
        public Finding {
            if (code == null || code.isBlank() || kind == null || kind.isBlank() || message == null || message.isBlank()) {
                throw new IllegalArgumentException("A compiler finding requires a code, kind and message");
            }
            Objects.requireNonNull(position, "position");
        }
    }
}
