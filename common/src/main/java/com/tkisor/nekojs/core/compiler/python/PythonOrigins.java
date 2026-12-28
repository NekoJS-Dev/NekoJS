package com.tkisor.nekojs.core.compiler.python;

import com.tkisor.nekojs.core.compiler.NekoCompileException;
import com.tkisor.nekojs.core.compiler.js.JsCode.Span;
import com.tkisor.nekojs.core.compiler.source.SourceText;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.function.IntUnaryOperator;

/// A node has an extent and a diagnostic anchor inside that extent. Repeated
/// literal values have distinct locations even when their records compare equal.
final class PythonOrigins {
    record Site(Span extent, int anchor) {}

    private final SourceText source;
    private final Map<Object, Site> sites;
    private final IntUnaryOperator physical;
    private final int depth;

    PythonOrigins(SourceText source) {
        this(source, new IdentityHashMap<>(), IntUnaryOperator.identity(), 0);
    }

    private PythonOrigins(SourceText source, Map<Object, Site> sites, IntUnaryOperator physical, int depth) {
        this.source = source;
        this.sites = sites;
        this.physical = physical;
        this.depth = depth;
    }

    PythonOrigins interpolation(PythonToken.ContentMap content, int offset) {
        if (depth >= 32) {
            var pos = content.at(offset);
            throw new NekoCompileException("f-string nesting limit exceeded",
                    pos.line() + 1, pos.column() + 1);
        }
        return new PythonOrigins(source, sites, i -> physical.applyAsInt(content.at(offset + i).offset()), depth + 1);
    }

    <T> T mark(T node, int start, int anchor, int end) {
        if (start >= 0 && end >= start) {
            int a = physical.applyAsInt(start);
            int b = physical.applyAsInt(end);
            sites.put(node, new Site(new Span(a, b), start == anchor ? a : physical.applyAsInt(anchor)));
        }
        return node;
    }

    Site get(Object node) { return sites.get(node); }

    int anchor(Object node) {
        return anchor(node, -1);
    }

    int anchor(Object node, int fallback) {
        var site = get(node);
        return site == null ? fallback : site.anchor();
    }

    int line(int offset) {
        return source.at(offset).line() + 1;
    }

    IllegalArgumentException error(int offset, String message) {
        if (offset < 0) return new IllegalArgumentException(message);
        var location = source.at(offset);
        return new NekoCompileException(message + " (python source line " + (location.line() + 1) + ")",
                location.line() + 1, location.column() + 1);
    }
}
