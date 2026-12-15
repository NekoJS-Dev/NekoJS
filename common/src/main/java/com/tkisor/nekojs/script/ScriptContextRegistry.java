package com.tkisor.nekojs.script;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.core.JavaClassLoadTelemetry;
import graal.graalvm.polyglot.Context;
import graal.graalvm.polyglot.Value;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;

/// Narrow callback registry. The runtime owns the Context and its scopes. No value in these
/// weak-key indexes may retain a Context through a guest Value, listener or cleanup action.
public final class ScriptContextRegistry {
    private static final Map<Context, ScriptType> contextToScriptType = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Context, String> contextToScriptId = Collections.synchronizedMap(new WeakHashMap<>());

    private static final Map<Context, WeakReference<Context>> boundContexts = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Context, WeakReference<ScriptScope.Group>> scopeGroups = new WeakHashMap<>();
    private static final Map<Context, WeakReference<Value>> contextToBindings = Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * Last id actually written to the JS global {@code __nekoCurrentScriptId}. Skips a repeated
     * cross-interop write when the value has not changed. Maintained only while telemetry is on; it
     * is cleared while telemetry is off so the first write after telemetry comes back always lands
     * and no stale value remains.
     */
    private static final Map<Context, String> lastWrittenScriptId = Collections.synchronizedMap(new WeakHashMap<>());

    private ScriptContextRegistry() {}

    public static void bind(Context context, ScriptType scriptType) {
        if (context != null && scriptType != null) {
            boundContexts.put(context, new WeakReference<>(context));
            contextToScriptType.put(context, scriptType);
        }
    }

    public static void unbind(Context context) {
        if (context == null) return;
        try {
            closeScopes(context);
        } finally {
            synchronized (scopeGroups) {
                scopeGroups.remove(context);
            }
            boundContexts.remove(context);
            contextToScriptType.remove(context);
            contextToScriptId.remove(context);
            contextToBindings.remove(context);
            lastWrittenScriptId.remove(context);
        }
    }

    /// Graal returns a restricted view from getCurrent(). Only the originally bound Context can
    /// be entered explicitly from a later host callback.
    public static Context currentContext() {
        try {
            return boundContext(Context.getCurrent());
        } catch (IllegalStateException noEnteredContext) {
            return null;
        }
    }

    private static Context boundContext(Context context) {
        var reference = boundContexts.get(context);
        return reference == null ? null : reference.get();
    }

    static ScriptScope.Group scopesOf(Context context) {
        if (context == null) return null;
        synchronized (scopeGroups) {
            ScriptScope.Group group = existingScopes(context);
            if (group == null) {
                group = new ScriptScope.Group();
                Context bound = boundContext(context);
                scopeGroups.put(bound == null ? context : bound, new WeakReference<>(group));
            }
            return group;
        }
    }

    private static ScriptScope.Group existingScopes(Context context) {
        synchronized (scopeGroups) {
            var reference = scopeGroups.get(context);
            return reference == null ? null : reference.get();
        }
    }

    public static void closeScope(Context context, String scriptId) {
        if (scriptId == null || scriptId.isBlank()) return;
        var group = existingScopes(context);
        if (group != null) group.closeEntry(scriptId);
    }

    public static void closeScopesByPrefix(Context context, String prefix) {
        if (prefix == null || prefix.isBlank()) return;
        var group = existingScopes(context);
        if (group != null) group.closeMatching(id -> id != null && id.startsWith(prefix));
    }

    public static void closeScopes(Context context) {
        var group = existingScopes(context);
        if (group != null) group.close();
    }

    public static ScriptType scriptTypeOf(Context context) {
        return contextToScriptType.get(context);
    }

    /// Returns the entry running in the calling thread's guest context, or null outside a script.
    public static String currentScriptId() {
        Context context;
        try {
            context = Context.getCurrent();
        } catch (IllegalStateException noEnteredContext) {
            return null;
        }
        return currentScriptIdOf(context);
    }

    public static String currentScriptIdOf(Context context) {
        return contextToScriptId.get(context);
    }

    public static String switchCurrentScriptId(Context context, String scriptId) {
        String previous = contextToScriptId.get(context);
        setCurrentScriptId(context, scriptId);
        return previous;
    }

    public static void restoreCurrentScriptId(Context context, String scriptId) {
        setCurrentScriptId(context, scriptId);
    }

    static void setCurrentScriptId(Context context, String scriptId) {
        if (context == null) return;
        if (scriptId == null || scriptId.isBlank()) {
            contextToScriptId.remove(context);
            publishScriptIdGlobal(context, null);
        } else {
            contextToScriptId.put(context, scriptId);
            publishScriptIdGlobal(context, scriptId);
        }
    }

    /// Mirrors the script ID to `__nekoCurrentScriptId` only when [JavaClassLoadTelemetry#isEnabled()].
    /// With telemetry off, callbacks still read the current ID from the local registry.
    private static void publishScriptIdGlobal(Context context, String scriptId) {
        if (!JavaClassLoadTelemetry.isEnabled()) {
            // Drop the deduplication entry too, so a write after telemetry comes back is not skipped
            lastWrittenScriptId.remove(context);
            return;
        }
        if (Objects.equals(lastWrittenScriptId.get(context), scriptId)) {
            return;
        }
        bindingsOf(context).putMember("__nekoCurrentScriptId", scriptId);
        lastWrittenScriptId.put(context, scriptId);
    }

    private static Value bindingsOf(Context context) {
        var reference = contextToBindings.get(context);
        Value bindings = reference == null ? null : reference.get();
        if (bindings == null) {
            bindings = context.getBindings("js");
            contextToBindings.put(context, new WeakReference<>(bindings));
        }
        return bindings;
    }
}
