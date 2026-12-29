package com.tkisor.nekojs.core.compiler.python;

import com.tkisor.nekojs.api.compiler.ScriptCompileResult.Position;
import com.tkisor.nekojs.core.compiler.source.SourceText;

import java.util.NavigableMap;
import java.util.TreeMap;

/// Physical extent is independent of the decoded literal and logical statement boundaries.
record PythonToken(Type type, String text, int line, int col, int start, int end, ContentMap content) {

    /// Escapes and normalized newlines change how string offsets relate to physical positions.
    /// Keep only the breakpoints where that relationship changes.
    public static final class ContentMap {
        private final SourceText source;
        private final NavigableMap<Integer, Integer> deltas = new TreeMap<>();

        ContentMap(SourceText source, int origin) {
            this.source = source;
            deltas.put(0, origin);
        }

        void resume(int decoded, int physical) {
            int delta = physical - decoded;
            if (deltas.lastEntry().getValue() != delta) deltas.put(decoded, delta);
        }

        Position at(int decoded) {
            return source.at(decoded + deltas.floorEntry(decoded).getValue());
        }
    }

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

    /// True if this is a NAME token with the given keyword text.
    public boolean isKw(String kw) { return type == Type.NAME && text.equals(kw); }
}
