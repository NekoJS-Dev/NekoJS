package com.tkisor.nekojs.api.compiler;

/// A compile-time [IllegalArgumentException] carrying the line and column in the original source.
public final class NekoCompileException extends IllegalArgumentException {
    private static final long serialVersionUID = 1L;

    private final int line;
    private final int column;

    public NekoCompileException(String message, int line, int column) {
        super(message);
        this.line = line;
        this.column = column;
    }

    /// Authored one-based line, or -1 when unknown.
    public int line() {
        return line;
    }

    /// Authored one-based column, or -1 when unknown.
    public int column() {
        return column;
    }
}
