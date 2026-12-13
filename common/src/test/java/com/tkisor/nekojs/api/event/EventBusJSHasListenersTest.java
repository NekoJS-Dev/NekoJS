package com.tkisor.nekojs.api.event;

import com.tkisor.nekojs.testfixture.TestPlatformInit;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.script.ScriptContextRegistry;
import graal.graalvm.polyglot.Context;
import graal.graalvm.polyglot.Value;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

/// [EventBusJS#hasListeners()] must detect Java listeners registered directly through
/// [EventBusJS#bus()], even when they bypass [EventBusJS#execute] and the script token list.
class EventBusJSHasListenersTest {

    @BeforeAll
    static void initPlatform() {
        // Listener registration initializes ScriptType, which needs a platform.
        TestPlatformInit.ensureInitialized();
    }

    @Test
    void hasListenersIsFalseWithoutAnyListener() {
        EventBusJS<String, Void> bus = EventBusJS.of(String.class);
        assertFalse(bus.hasListeners());
    }

    @Test
    void hasListenersIsTrueForDirectJavaListener() {
        EventBusJS<String, Void> bus = EventBusJS.of(String.class);
        Consumer<String> listener = ignored -> { };
        bus.bus().listen(listener);
        assertTrue(bus.hasListeners(), "Java 直接注册的监听器应被 isEmpty() 兜底分支发现");
    }

    @Test
    void hasListenersReturnsFalseAfterDirectListenerUnregistered() {
        EventBusJS<String, Void> bus = EventBusJS.of(String.class);
        EventListenerToken<String> token = bus.bus().listen(ignored -> { });
        assertTrue(bus.hasListeners());
        assertTrue(bus.bus().unregister(token), "unregister 应成功");
        assertFalse(bus.hasListeners());
    }

    @Test
    void selectiveCommitKeepsUnrelatedOwnersAndNewTokensAfterCleanup() {
        EventBusJS<String, String> bus = EventBusJS.of(String.class, false, DispatchKey.string());
        try (Context old = Context.create("js"); Context next = Context.create("js")) {
            ScriptContextRegistry.bind(old, ScriptType.SERVER);
            ScriptContextRegistry.bind(next, ScriptType.SERVER);
            try {
                Value oldCallback = old.eval("js", "event => {}");
                Value nextCallback = next.eval("js", "event => {}");
                new EventBusJS.PendingListener(bus, (byte) 0, oldCallback, old.asValue("old"),
                        ScriptType.SERVER, "pack/a.js").activate();
                var replacement = new EventBusJS.PendingListener(bus, (byte) 0, nextCallback, next.asValue("next"),
                        ScriptType.SERVER, "pack/a.js");
                replacement.prepareForActivation();
                var first = bus.preparePendingListeners(ScriptType.SERVER, List.of(replacement), owner -> {
                    bus.clearTokensByPrefix(ScriptType.SERVER, "pack/");
                    return true;
                });
                first.finish();
                assertEquals(Set.of("next"), bus.registeredKeys());

                new EventBusJS.PendingListener(bus, (byte) 0, oldCallback, old.asValue("other"),
                        ScriptType.SERVER, "pack-two/b.js").activate();
                var second = bus.preparePendingListeners(ScriptType.SERVER, List.of(), oldCallback.getContext()::equals);
                second.finish();
                assertEquals(Set.of("next"), bus.registeredKeys());
                bus.clearTokens(ScriptType.SERVER, "pack/a.js");
                assertFalse(bus.hasListeners());
            } finally {
                ScriptContextRegistry.unbind(old);
                ScriptContextRegistry.unbind(next);
            }
        }
    }

    @Test
    void pendingActivationFailureLeavesTheOldListenerRouteIntact() {
        EventBusJS<String, String> bus = EventBusJS.of(String.class, false, DispatchKey.string());
        try (Context context = Context.newBuilder("js").allowAllAccess(true).build()) {
            ScriptContextRegistry.bind(context, ScriptType.SERVER);
            Value listener = context.eval("js", "(function () {})");
            EventBusJS.PendingListener old = new EventBusJS.PendingListener(
                    bus, (byte) 0, listener, null, ScriptType.SERVER, "old");
            old.activate();

            Value invalidKey = context.eval("js", "({ notAString: true })");
            EventBusJS.PendingListener candidate = new EventBusJS.PendingListener(
                    bus, (byte) 0, listener, invalidKey, ScriptType.SERVER, "candidate");
            assertThrows(Throwable.class,
                    () -> bus.commitPendingListeners(ScriptType.SERVER, List.of(candidate)));
            assertTrue(bus.hasListeners(), "activation failure must not clear the old route");
            old.deactivate();
            ScriptContextRegistry.unbind(context);
        }
    }
}
