package com.tkisor.nekojs.probe2.ir;

import org.jetbrains.annotations.Nullable;

import java.util.Objects;

/// A documentation entry attached to a declaration.
///
/// Reflection cannot produce these: they come from the `@Doc` / `@Param` / `@Return` annotations or
/// from a plugin. Keeping them structured rather than as pre-formatted text lets every backend
/// choose its own comment syntax without re-parsing prose.
public interface Comment {

    /// Free-form prose. One entry per source line or paragraph.
    record Text(String text) implements Comment {
        public Text {
            Objects.requireNonNull(text, "text == null");
        }
    }

    /// A parameter description from `@Param`.
    record Param(String name, String text) implements Comment {
        public Param {
            Objects.requireNonNull(name, "name == null");
            Objects.requireNonNull(text, "text == null");
        }
    }

    /// A return description from `@Return`.
    record Return(String text) implements Comment {
        public Return {
            Objects.requireNonNull(text, "text == null");
        }
    }

    /// @return the prose carried by this entry, without the tag that introduced it.
    ///
    /// Every implementation exposes this as its record accessor, so backends can read the prose
    /// without matching on the kind.
    String text();

    /// @return the parameter name for [Param], `null` for every other kind
    default @Nullable String parameterName() {
        return this instanceof Param param ? param.name() : null;
    }
}
