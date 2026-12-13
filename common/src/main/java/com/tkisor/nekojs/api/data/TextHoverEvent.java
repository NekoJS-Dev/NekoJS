package com.tkisor.nekojs.api.data;

import java.util.Objects;

/// A rich text hover event that displays text via [ShowText].
public sealed interface TextHoverEvent permits TextHoverEvent.ShowText {

    /** The action name, exposed to scripts as {@code event.action}. */
    String action();

    /** Shows a piece of text. {@code text} is another {@link TextValue} and can carry its own
     * style. */
    record ShowText(TextValue text) implements TextHoverEvent {
        public ShowText { Objects.requireNonNull(text, "text"); }
        @Override public String action() { return "showText"; }
    }
}
