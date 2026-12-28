package com.tkisor.nekojs.core.compiler.js;

import com.tkisor.nekojs.core.compiler.MappedWriter;

import java.util.ArrayList;
import java.util.List;

/// The target tree can retain a parsed JavaScript region with typed children lowered in place.
@FunctionalInterface
public interface JsCode {
    void print(MappedWriter out);

    record Span(int start, int end) {
        public Span {
            if (start < 0 || end < start) throw new IllegalArgumentException("Invalid source span");
        }
    }

    record Child(Span span, JsCode value) {}

    record Region(Span span, List<Child> children) implements JsCode {
        public Region {
            children = List.copyOf(children);
        }

        @Override
        public void print(MappedWriter out) {
            int cursor = span.start;
            for (Child child : children) {
                out.copy(cursor, child.span.start);
                child.value.print(out);
                cursor = child.span.end;
            }
            out.copy(cursor, span.end);
        }
    }

    record Sequence(List<JsCode> nodes) implements JsCode {
        public Sequence { nodes = List.copyOf(nodes); }
        @Override public void print(MappedWriter out) {
            for (JsCode node : nodes) node.print(out);
        }
    }

    record Synthetic(String text) implements JsCode {
        @Override public void print(MappedWriter out) { out.synthetic(text); }
    }

    record Text(String text, int origin) implements JsCode {
        @Override public void print(MappedWriter out) { out.anchored(text, origin); }
    }

    /// Compose generated punctuation with child nodes that retain their own origins.
    /// Only compiler-owned strings or typed output nodes are valid here.
    static JsCode compose(int origin, Object... parts) {
        if (parts.length == 1) {
            if (parts[0] instanceof JsCode code) return code;
            if (parts[0] instanceof String text) return new Text(text, origin);
        }
        return new Fragment(origin, parts);
    }

    final class Fragment implements JsCode {
        private final int origin;
        private final Object[] parts;

        private Fragment(int origin, Object[] parts) {
            this.origin = origin;
            this.parts = parts;
        }

        @Override public void print(MappedWriter out) {
            for (Object part : parts) {
                if (part instanceof String text) out.anchored(text, origin);
                else if (part instanceof JsCode code) code.print(out);
                else throw new IllegalStateException("Expected generated syntax or a JavaScript node");
            }
        }
    }

    static JsCode join(List<? extends JsCode> parts, String separator, int origin) {
        if (parts.isEmpty()) return new Text("", origin);
        if (parts.size() == 1) return parts.getFirst();
        List<JsCode> result = new ArrayList<>(parts.size() * 2);
        for (JsCode part : parts) {
            if (!result.isEmpty()) result.add(new Text(separator, origin));
            result.add(part);
        }
        return new Sequence(result);
    }

    record Call(JsCode callee, List<JsCode> arguments, int origin) implements JsCode {
        public Call { arguments = List.copyOf(arguments); }

        @Override public void print(MappedWriter out) {
            callee.print(out);
            out.anchored("(", origin);
            separated(arguments, out, origin);
            out.anchored(")", origin);
        }
    }

    static void separated(List<? extends JsCode> values, MappedWriter out, int origin) {
        boolean first = true;
        for (JsCode value : values) {
            if (!first) out.anchored(", ", origin);
            value.print(out);
            first = false;
        }
    }

    static String quote(String value) {
        StringBuilder result = new StringBuilder("'");
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '\n' -> result.append("\\n");
                case '\r' -> result.append("\\r");
                case '\t' -> result.append("\\t");
                case '\\', '\'' -> result.append('\\').append(c);
                default -> {
                    if (c < 32 || c == '\u2028' || c == '\u2029' || Character.isSurrogate(c)) {
                        result.append("\\u").append(Integer.toHexString(0x10000 | c), 1, 5);
                    } else result.append(c);
                }
            }
        }
        return result.append('\'').toString();
    }
}
