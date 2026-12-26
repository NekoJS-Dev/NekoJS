package com.tkisor.nekojs.api.event;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.plugin.BootstrapRollback;
import graal.graalvm.polyglot.PolyglotException;
import graal.graalvm.polyglot.Context;

/// Routes script errors to the runtime's [Reporter]. Until [#set] installs one, reports are
/// discarded and error queries return `false` or zero.
public final class ScriptErrorReporter {
    private static volatile Reporter instance = Reporter.NOOP;

    private ScriptErrorReporter() {}

    /// Calls may arrive on any thread, and script reloads reuse the reporter.
    /// Implementations must synchronize access to shared error state.
    public interface Reporter {
        void recordCallbackError(ScriptType type, String callbackKind, Throwable throwable);

        default void recordCallbackError(Object context, ScriptType type, String callbackKind, Throwable throwable) {
            recordCallbackError(type, callbackKind, throwable);
        }

        /// Records a Graal exception from an event callback.
        default void recordEventError(ScriptType type, PolyglotException error) {
            recordCallbackError(type, "event", error);
        }

        default void recordEventError(Object context, ScriptType type, PolyglotException error) {
            recordCallbackError(context, type, "event", error);
        }

        /// Returns whether the tracker currently holds any errors.
        default boolean hasErrors() {
            return false;
        }

        /// Returns the number of distinct errors currently in the tracker, excluding repeat occurrences.
        default int errorCount() {
            return 0;
        }

        Reporter NOOP = (type, kind, throwable) -> {};
    }

    public static void set(Reporter reporter) {
        var previous = instance;
        var next = reporter == null ? Reporter.NOOP : reporter;
        BootstrapRollback.onFailure(() -> { if (instance == next) instance = previous; });
        instance = next;
    }

    public static void recordCallbackError(ScriptType type, String callbackKind, Throwable throwable) {
        instance.recordCallbackError(type, callbackKind, throwable);
    }

    static void recordCallbackError(Context context, ScriptType type, String callbackKind, Throwable throwable) {
        instance.recordCallbackError((Object) context, type, callbackKind, throwable);
    }

    /** Internal bridge used without exposing Context in preparation-layer signatures. */
    static void recordCallbackError(Object context, ScriptType type, String callbackKind, Throwable throwable) {
        if (context instanceof Context polyglotContext) {
            recordCallbackError(polyglotContext, type, callbackKind, throwable);
        } else {
            recordCallbackError(type, callbackKind, throwable);
        }
    }

    /// Reports an event callback failure through the installed [Reporter].
    public static void recordEventError(ScriptType type, PolyglotException error) {
        instance.recordEventError(type, error);
    }

    static void recordEventError(Context context, ScriptType type, PolyglotException error) {
        instance.recordEventError((Object) context, type, error);
    }

    public static boolean hasErrors() {
        return instance.hasErrors();
    }

    public static int errorCount() {
        return instance.errorCount();
    }
}
