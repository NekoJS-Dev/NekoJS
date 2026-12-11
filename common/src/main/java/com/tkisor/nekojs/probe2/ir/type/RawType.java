package com.tkisor.nekojs.probe2.ir.type;

import java.util.Objects;

/// Text that a backend emits verbatim, for shapes no structured [Type] can express.
///
/// This is the escape hatch for synthetic IR: it is the only way to name something that is not a
/// loaded Java class without pretending to be a [JavaType]. Because it carries no structure, no
/// backend can reason about it — a raw type is terminal, never resolved or matched.
public final class RawType implements Type {
    public final String text;

    /// @throws IllegalArgumentException if `text` is blank
    public RawType(String text) {
        Objects.requireNonNull(text, "text == null");
        if (text.isBlank()) {
            throw new IllegalArgumentException("raw type text is blank");
        }
        this.text = text;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof RawType other && text.equals(other.text);
    }

    @Override
    public int hashCode() {
        return Objects.hash(RawType.class, text);
    }

    @Override
    public String toString() {
        return "RawType[" + text + "]";
    }
}
