package com.tkisor.nekojs.api.data;

import java.util.Objects;

/// Platform-independent click action for rich text.
public sealed interface TextClickEvent permits
        TextClickEvent.RunCommand,
        TextClickEvent.SuggestCommand,
        TextClickEvent.OpenUrl,
        TextClickEvent.OpenFile,
        TextClickEvent.CopyToClipboard,
        TextClickEvent.ChangePage {

    /** The action name, exposed to scripts as {@code event.action}. */
    String action();

    /** The action value: a command, url, file, clipboard text or page number string. */
    String value();

    /** Runs a command. The player needs the matching permission. */
    record RunCommand(String command) implements TextClickEvent {
        public RunCommand { Objects.requireNonNull(command, "command"); }
        @Override public String action() { return "runCommand"; }
        @Override public String value() { return command; }
    }

    /** Suggests a command: fills it into the chat box without running it. */
    record SuggestCommand(String command) implements TextClickEvent {
        public SuggestCommand { Objects.requireNonNull(command, "command"); }
        @Override public String action() { return "suggestCommand"; }
        @Override public String value() { return command; }
    }

    /** Opens a URL. */
    record OpenUrl(String url) implements TextClickEvent {
        public OpenUrl { Objects.requireNonNull(url, "url"); }
        @Override public String action() { return "openUrl"; }
        @Override public String value() { return url; }
    }

    /** Opens a file. Client side only. */
    record OpenFile(String path) implements TextClickEvent {
        public OpenFile { Objects.requireNonNull(path, "path"); }
        @Override public String action() { return "openFile"; }
        @Override public String value() { return path; }
    }

    /// Copies text to the clipboard. Platforms without clipboard support ignore this action.
    record CopyToClipboard(String text) implements TextClickEvent {
        public CopyToClipboard { Objects.requireNonNull(text, "text"); }
        @Override public String action() { return "copyToClipboard"; }
        @Override public String value() { return text; }
    }

    /** Turns a book page. Only takes effect inside the book UI. */
    record ChangePage(int page) implements TextClickEvent {
        @Override public String action() { return "changePage"; }
        @Override public String value() { return Integer.toString(page); }
    }
}
