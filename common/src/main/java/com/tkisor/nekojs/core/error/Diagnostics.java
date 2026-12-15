package com.tkisor.nekojs.core.error;

import com.tkisor.nekojs.NekoJS;

/// Reports host failures; [ErrorTracker] handles failures attributed to scripts.
/// Use a stable lowercase scope such as `script-discovery` so hosts can filter reports.
/// The root logger handles reports by default and when an installed sink fails.
public final class Diagnostics {

    public enum Severity { WARN, ERROR }

    /** One diagnostic report: scope identifies the subsystem, message is meant for the user,
     * throwable may be null. */
    public record Event(String scope, Severity severity, String message, Throwable throwable) {}

    @FunctionalInterface
    public interface Sink {
        void accept(Event event);
    }

    private static volatile Sink sink = Diagnostics::logToRootLogger;

    private Diagnostics() {}

    /** Swaps in the host's sink; passing null restores the default root logger behavior. */
    public static void install(Sink newSink) {
        sink = newSink == null ? Diagnostics::logToRootLogger : newSink;
    }

    public static void report(String scope, Severity severity, String message) {
        report(scope, severity, message, null);
    }

    public static void report(String scope, Severity severity, String message, Throwable throwable) {
        if (scope == null || scope.isBlank()) {
            scope = "nekojs";
        }
        Event event = new Event(scope, severity, message, throwable);
        try {
            sink.accept(event);
        } catch (Throwable suppressed) {
            logToRootLogger(event);
        }
    }

    private static void logToRootLogger(Event event) {
        String line = "[" + event.scope() + "] " + event.message();
        if (event.severity() == Severity.ERROR) {
            NekoJS.LOGGER.error(line, event.throwable());
        } else {
            NekoJS.LOGGER.warn(line, event.throwable());
        }
    }
}
