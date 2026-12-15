package com.tkisor.nekojs.script;

import com.tkisor.nekojs.api.ScriptType;
import graal.graalvm.polyglot.Context;
import graal.graalvm.polyglot.Value;

import java.util.function.IntSupplier;

/// Registration identity retained only by the callback's owning resources. The Context distinguishes
/// pack instances and generations even when they run entries with the same script id.
public record ScriptOwner(ScriptType type, Context context, String scriptId, ScriptScope scope) {
    public ScriptOwner(ScriptType type, Context context, String scriptId) {
        this(type, context, scriptId,
                (context == null ? new ScriptScope.Group() : ScriptContextRegistry.scopesOf(context)).scope(scriptId));
    }

    public static ScriptOwner capture(ScriptType type, Context context) {
        return new ScriptOwner(type, context, ScriptContextRegistry.currentScriptIdOf(context));
    }

    public boolean isActive() {
        return scope.isActive();
    }

    /// Host command handlers need an entered Context for nested registrations. As with guest
    /// callbacks, an obsolete entry never executes or changes the current script id.
    public int invokeInt(IntSupplier callback) {
        if (!isActive() || context == null || ScriptManager.isContextDead(context)) return 0;
        ScriptManager.noteCallbackEnter();
        try {
            context.enter();
            try {
                String previous = ScriptContextRegistry.currentScriptIdOf(context);
                try {
                    ScriptContextRegistry.setCurrentScriptId(context, scriptId);
                    return callback.getAsInt();
                } finally {
                    ScriptContextRegistry.restoreCurrentScriptId(context, previous);
                }
            } finally {
                context.leave();
            }
        } finally {
            ScriptManager.noteCallbackExit();
        }
    }

    /// Execute on the owner thread. Only a boolean true from a cancellable callback cancels delivery.
    public boolean invoke(Value callback, boolean cancellable, Object... args) {
        if (!isActive()) return false;
        try (var invocation = new CallbackScope(context, ScriptContextRegistry.currentScriptIdOf(context))) {
            // Include the telemetry write in the scope: it can fail on a terminated Context.
            ScriptContextRegistry.setCurrentScriptId(context, scriptId);
            if (cancellable) {
                Value result = callback.execute(args);
                return result.isBoolean() && result.asBoolean();
            }
            callback.executeVoid(args);
            return false;
        }
    }

    private record CallbackScope(Context context, String previousScriptId) implements AutoCloseable {
        CallbackScope {
            ScriptManager.noteCallbackEnter();
        }

        @Override
        public void close() {
            try {
                ScriptContextRegistry.restoreCurrentScriptId(context, previousScriptId);
            } finally {
                ScriptManager.noteCallbackExit();
            }
        }
    }
}
