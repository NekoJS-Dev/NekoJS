package com.tkisor.nekojs.script;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.event.EventBusJS;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.error.DefaultErrorTracker;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.lifecycle.ScriptLifecycleGate;
import com.tkisor.nekojs.core.node.NekoNodeTimers;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import graal.graalvm.polyglot.Context;
import graal.graalvm.polyglot.proxy.ProxyExecutable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class ScriptScopeTest {
    private static final String ENTRY = "worldpacks/one/main.js";

    @BeforeAll
    static void initializePlatform() {
        TestPlatformInit.ensureInitialized();
    }

    @Test
    void sameIdInTwoContextsAndSameContextReplacementHaveDistinctLifetimes() {
        try (var active = Context.newBuilder("js").build(); var candidate = Context.newBuilder("js").build()) {
            var group = ScriptContextRegistry.scopesOf(active);
            ScriptContextRegistry.bind(active, ScriptType.SERVER);
            ScriptContextRegistry.bind(candidate, ScriptType.SERVER);
            try {
                assertSame(group, ScriptContextRegistry.scopesOf(active));
                var bus = EventBusJS.<String, Void>of(String.class);
                ScriptContextRegistry.switchCurrentScriptId(active, ENTRY);
                ScriptContextRegistry.switchCurrentScriptId(candidate, ENTRY);
                var old = ScriptOwner.capture(ScriptType.SERVER, active);
                var next = ScriptOwner.capture(ScriptType.SERVER, candidate);
                var oldCallback = active.eval("js", "() => { throw Error('obsolete callback'); }");
                bus.execute(active.eval("js", "() => globalThis.called = true"));
                bus.execute(candidate.eval("js", "() => globalThis.called = true"));
                assertEquals(1, old.scope().resourceCount());
                assertEquals(1, next.scope().resourceCount());

                ScriptContextRegistry.closeScope(active, ENTRY);
                ScriptContextRegistry.closeScope(active, ENTRY);
                var replacement = ScriptOwner.capture(ScriptType.SERVER, active);
                assertNotSame(old.scope(), replacement.scope());
                assertTrue(replacement.isActive());
                assertTrue(next.isActive());
                assertFalse(old.invoke(oldCallback, true));
                assertEquals(0, old.invokeInt(() -> fail("A closed owner cannot re-enter the guest")));
                assertEquals(0, old.scope().resourceCount());
                bus.post("test");
                assertFalse(active.getBindings("js").hasMember("called"));
                assertTrue(candidate.getBindings("js").getMember("called").asBoolean());
                ScriptContextRegistry.unbind(candidate);
                assertFalse(bus.hasListeners());
                assertFalse(next.isActive());
                assertTrue(replacement.isActive());
            } finally {
                ScriptContextRegistry.unbind(active);
                ScriptContextRegistry.unbind(candidate);
            }
        }
    }

    @Test
    void closeDetachesOnceAndContinuesAfterFailuresWithoutClosingOtherPacks() {
        try (var context = Context.newBuilder("js").build()) {
            ScriptContextRegistry.bind(context, ScriptType.SERVER);
            try {
                var first = new ScriptOwner(ScriptType.SERVER, context, ENTRY);
                var second = new ScriptOwner(ScriptType.SERVER, context, "worldpacks/one/other.js");
                var retained = new ScriptOwner(ScriptType.SERVER, context, "worldpacks/two/main.js");
                var host = ScriptOwner.capture(ScriptType.SERVER, context);
                var actions = new ArrayList<String>();
                var cancelled = first.scope().onClose(() -> fail("Detached action executed"));
                cancelled.detach();
                cancelled.detach();
                first.scope().onClose(() -> actions.add("first"));
                second.scope().onClose(() -> {
                    assertFalse(first.isActive(), "Invalidate all selected entries before releasing any resource");
                    throw new IllegalStateException("cleanup failure");
                });
                retained.scope().onClose(() -> actions.add("retained"));
                assertEquals(1, first.scope().resourceCount());
                assertThrows(IllegalStateException.class, () ->
                        ScriptContextRegistry.closeScopesByPrefix(context, "worldpacks/one/"));
                ScriptContextRegistry.closeScopesByPrefix(context, "worldpacks/one/");
                second.scope().onClose(() -> actions.add("late")).detach();
                assertEquals(List.of("first", "late"), actions);
                assertTrue(retained.isActive());
                assertTrue(host.isActive());
                ScriptContextRegistry.closeScopes(context);
                ScriptContextRegistry.closeScopes(context);
                assertFalse(host.isActive());
                assertFalse(ScriptOwner.capture(ScriptType.SERVER, context).isActive());
                assertEquals(List.of("first", "late", "retained"), actions);
            } finally {
                ScriptContextRegistry.unbind(context);
            }
        }
    }

    @Test
    void unbindStillClearsIndexesAndTimersAfterCleanupFailure() {
        try (var context = Context.newBuilder("js").build();
             var timers = new NekoNodeTimers(ScriptType.SERVER,
                     new DefaultErrorTracker(NekoJSPaths.get(), SandboxConfig.defaultConfig()))) {
            ScriptContextRegistry.bind(context, ScriptType.SERVER);
            try {
                ScriptContextRegistry.switchCurrentScriptId(context, ENTRY);
                var owner = ScriptOwner.capture(ScriptType.SERVER, context);
                timers.setImmediate(context.eval("js", "() => globalThis.obsolete = true"));
                timers.setInterval(context.eval("js", "() => globalThis.obsolete = true"), 60_000);
                owner.scope().onClose(() -> { throw new IllegalStateException("fixture cleanup failure"); });
                assertThrows(IllegalStateException.class, () -> ScriptContextRegistry.unbind(context));
                assertNull(ScriptContextRegistry.scriptTypeOf(context));
                assertNull(ScriptContextRegistry.currentScriptIdOf(context));
                assertFalse(timers.hasPendingCallbacks());
                assertEquals(0, owner.scope().resourceCount());
                ScriptContextRegistry.bind(context, ScriptType.SERVER);
                ScriptContextRegistry.switchCurrentScriptId(context, ENTRY);
                assertTrue(ScriptOwner.capture(ScriptType.SERVER, context).isActive());
                timers.flushReadyCallbacks();
                assertFalse(context.getBindings("js").hasMember("obsolete"));
                assertFalse(owner.isActive());
            } finally {
                ScriptContextRegistry.unbind(context);
            }
        }
    }

    @Test
    void nestedRegistrationsShareTheEntryAndCompletedResourcesDoNotAccumulate() throws Exception {
        try (var context = Context.newBuilder("js").build();
             var timers = new NekoNodeTimers(ScriptType.SERVER,
                     new DefaultErrorTracker(NekoJSPaths.get(), SandboxConfig.defaultConfig()))) {
            ScriptContextRegistry.bind(context, ScriptType.SERVER);
            try {
                var bus = EventBusJS.<String, Void>of(String.class);
                var derived = EventBusJS.<String, Void>of(String.class);
                var owner = new ScriptOwner(ScriptType.SERVER, context, ENTRY);
                var callback = context.eval("js", "() => true");
                ScriptContextRegistry.switchCurrentScriptId(context, "caller.js");
                assertEquals(42, owner.invokeInt(() -> {
                    assertSame(context, ScriptContextRegistry.currentContext());
                    assertEquals(ENTRY, ScriptContextRegistry.currentScriptId());
                    assertTrue(ScriptLifecycleGate.isInCallback());
                    bus.execute(callback);
                    for (int i = 0; i < 100; i++) {
                        timers.clearInterval(timers.setInterval(callback, 60_000));
                        derived.execute(callback);
                        derived.clearTokens(ScriptType.SERVER, ENTRY);
                        bus.post("repeated");
                    }
                    return 42;
                }));
                assertFalse(ScriptLifecycleGate.isInCallback());
                assertNull(ScriptContextRegistry.currentContext());
                assertEquals("caller.js", ScriptContextRegistry.currentScriptIdOf(context));
                assertEquals(1, owner.scope().resourceCount());
                assertFalse(timers.hasPendingCallbacks());
                assertFalse(derived.hasListeners());
                bus.clearTokens(ScriptType.SERVER);
                assertEquals(0, owner.scope().resourceCount());

                context.getBindings("js").putMember("derive", (ProxyExecutable) args -> {
                    derived.execute(callback);
                    timers.setTimeout(callback, 60_000);
                    return null;
                });
                owner.invokeInt(() -> timers.setImmediate(context.eval("js", "() => derive()")));
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                while (!derived.hasListeners() && System.nanoTime() < deadline) {
                    timers.flushReadyCallbacks();
                    if (!derived.hasListeners()) Thread.sleep(1);
                }
                assertTrue(derived.hasListeners());
                assertTrue(timers.hasPendingCallbacks());
                assertEquals(2, owner.scope().resourceCount(), "The completed one-shot must detach its hook");
                ScriptContextRegistry.closeScope(context, ENTRY);
                assertFalse(derived.hasListeners());
                assertFalse(timers.hasPendingCallbacks());
                assertEquals(0, owner.scope().resourceCount());
            } finally {
                ScriptContextRegistry.unbind(context);
            }
        }
    }
}
