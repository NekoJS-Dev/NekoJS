package com.tkisor.nekojs.core.compiler;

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

    /** Authored 1-based line, or {@code -1} when unknown. */
    public int line() {
        return line;
    }

    /** Authored 1-based column, or {@code -1} when unknown. */
    public int column() {
        return column;
    }
}
