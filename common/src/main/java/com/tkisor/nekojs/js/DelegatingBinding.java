package com.tkisor.nekojs.js;

import graal.graalvm.polyglot.Context;
import graal.graalvm.polyglot.Value;
import graal.graalvm.polyglot.proxy.ProxyObject;

import java.util.LinkedHashSet;
import java.util.Set;

/// Resolves extension names on the helper and other names on the target class.
/// Extensions affect only this binding, not the class returned by `Java.type`.
public final class DelegatingBinding implements ProxyObject {
    private final Object helperObj;
    private final Class<?> targetClassObj;
    private final Set<String> extensions;

    private volatile Value helperValue;
    private volatile Value targetValue;
    private volatile Context boundContext;

    public DelegatingBinding(Object helper, Class<?> targetClass, Set<String> extensions) {
        this.helperObj = helper;
        this.targetClassObj = targetClass;
        this.extensions = Set.copyOf(extensions);
    }

    public Set<String> extensions() {
        return extensions;
    }

    /** Target MC class the proxy delegates to; probe merges this class's static members into the
     * .d.ts of the global binding. */
    public Class<?> targetClass() {
        return targetClassObj;
    }

    /// Wrap objects only inside the current Context. Cached [Value] instances belong
    /// to that Context and must be replaced when the Context changes.
    private void ensure() {
        Context current = Context.getCurrent();
        if (helperValue == null || boundContext != current) {
            boundContext = current;
            helperValue = Value.asValue(helperObj);
            targetValue = Value.asValue(targetClassObj);
        }
    }

    @Override
    public Object getMember(String key) {
        ensure();
        if (extensions.contains(key)) {
            return helperValue.getMember(key);
        }
        return targetValue.getMember(key);
    }

    @Override
    public boolean hasMember(String key) {
        ensure();
        if (extensions.contains(key)) {
            return helperValue.hasMember(key);
        }
        return targetValue.hasMember(key);
    }

    @Override
    public Object getMemberKeys() {
        ensure();
        Set<String> keys = new LinkedHashSet<>(extensions);
        try {
            if (targetValue.hasMembers()) {
                targetValue.getMemberKeys().forEach(keys::add);
            }
        } catch (Throwable ignored) {
            // Some host objects cannot enumerate member keys; ignore the failure, getMember delegation
            // still works
        }
        return keys.toArray();
    }

    @Override
    public void putMember(String key, Value value) {
        // Read-only binding: scripts cannot overwrite it
    }
}
