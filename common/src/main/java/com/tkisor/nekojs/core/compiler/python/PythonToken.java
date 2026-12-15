package com.tkisor.nekojs.core.compiler.python;

/// A token and its source position from [PythonLexer].
public record PythonToken(Type type, String text, int line, int col) {

    public enum Type {
        NAME,       // Identifiers and keywords; the parser distinguishes them by text.
        INT,
        FLOAT,
        STRING,     // Escapes are decoded except in raw strings.
        FSTRING,    // Escapes are decoded before FStringParser handles interpolation.
        OP,         // Operators and punctuation retain their literal text.
        NEWLINE,    // end of logical line
        INDENT,
        DEDENT,
        EOF
    }

    public boolean is(Type t) { return type == t; }

    /// Tests the literal text of an operator or punctuation token.
    public boolean isOp(String op) { return type == Type.OP && text.equals(op); }

    /** True if this is a NAME token with the given keyword text. */
    public boolean isKw(String kw) { return type == Type.NAME && text.equals(kw); }
}
