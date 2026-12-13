package com.tkisor.nekojs.core.state;

import graal.graalvm.polyglot.Value;

/// Classifies {@link Value} instances and polyglot proxies at write time. Inside an entered
/// context, `Value.asValue(v).getContext()` can also return that context for host values,
/// which should survive reloads.
///
/// {@link GlobalStore#evictGuestOwned} uses the recorded flag because accessing a proxy
/// after its context closes can throw.
final class GuestValues {

    private GuestValues() {}

    /** Whether the value is bound to some guest Context: a guest function, a guest object or a Value. */
    static boolean isGuest(Object value) {
        if (value == null) return false;
        if (value instanceof Value) return true;
        // Check both original and relocated polyglot package names.
        String className = value.getClass().getName();
        return className.startsWith("com.oracle.truffle.polyglot.")
                || className.startsWith("org.graalvm.polyglot.")
                || className.startsWith("graal.graalvm.polyglot.proxy.");
    }
}
