package com.tkisor.nekojs.core.node;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.error.DefaultErrorTracker;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.lifecycle.ScriptLifecycleGate;
import com.tkisor.nekojs.script.ScriptContextRegistry;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import graal.graalvm.polyglot.Context;
import graal.graalvm.polyglot.proxy.ProxyExecutable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

/// Verifies timer capacity and callback ownership. Capacity tests use delayed null callbacks
/// to discover the registration limit independently of guest execution budgets.
class NekoNodeTimersTest {

    /** A safety bound far above any real limit, so a broken limit fails instead of looping forever. */
    private static final int SAFETY_BOUND = 100_000;

    private NekoNodeTimers timers;

    @BeforeAll
    static void initPlatform() {
        TestPlatformInit.ensureInitialized();
    }

    @BeforeEach
    void newTimers() {
        timers = new NekoNodeTimers(ScriptType.SERVER, new DefaultErrorTracker(NekoJSPaths.get(), SandboxConfig.defaultConfig()));
    }

    @AfterEach
    void closeTimers() {
        timers.close();
    }

    @Test
    void setTimeoutRegistrationIsBounded() {
        int registered = registerUntilRejected(true);
        assertTrue(registered > 0, "首次注册必须成功");
        assertTrue(registered < SAFETY_BOUND, "setTimeout 注册必须有上限（否则 OOM）");
    }

    @Test
    void clearIntervalRegistrationIsBounded() {
        int registered = registerUntilRejected(false);
        assertTrue(registered > 0, "首次注册必须成功");
        assertTrue(registered < SAFETY_BOUND, "setInterval 注册必须有上限（否则 OOM）");
    }

    @Test
    void clearTimeoutReleasesCapacity() {
        int lastId = -1;
        int registered = 0;
        for (int i = 0; i < SAFETY_BOUND; i++) {
            try {
                lastId = timers.setTimeout(null, 60_000L);
                registered++;
            } catch (IllegalStateException e) {
                break;
            }
        }
        assertTrue(registered > 0 && registered < SAFETY_BOUND, "注册必须先到达上限");
        timers.clearTimeout(lastId);
        assertDoesNotThrow(() -> timers.setTimeout(null, 60_000L), "clear 之后名额释放，应可继续注册");
    }

    @Test
    void completedCallbackDoesNotOwnLaterHostRegistrations() throws Exception {
        try (Context context = Context.newBuilder("js").build()) {
            ScriptContextRegistry.bind(context, ScriptType.SERVER);
            try {
                List<String> scripts = new ArrayList<>();
                context.getBindings("js").putMember("observe", (ProxyExecutable) args -> {
                    scripts.add(ScriptContextRegistry.currentScriptId());
                    return null;
                });
                var callback = context.eval("js", "() => observe()");
                ScriptContextRegistry.switchCurrentScriptId(context, "packs/a/first.js");
                timers.setInterval(callback, 5);
                ScriptContextRegistry.restoreCurrentScriptId(context, null);
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (scripts.isEmpty() && System.nanoTime() < deadline) {
                    timers.flushReadyCallbacks();
                    if (scripts.isEmpty()) Thread.sleep(1);
                }
                assertFalse(scripts.isEmpty());
                assertEquals("packs/a/first.js", scripts.getFirst());
                assertFalse(ScriptLifecycleGate.isInCallback());
                assertNull(ScriptContextRegistry.currentScriptIdOf(context));

                int unowned = timers.setTimeout(callback, 60_000);
                timers.cancelScriptByPrefix("packs/a/");
                assertTrue(timers.hasPendingCallbacks(), "A host timer must not inherit the last interval owner");
                timers.clearTimeout(unowned);
                assertFalse(timers.hasPendingCallbacks(), "Prefix cancellation must remove queued interval ticks");
            } finally {
                ScriptContextRegistry.unbind(context);
            }
        }
    }

    @Test
    void closeRejectsLateRegistrationAndClearsPendingCallbacks() {
        timers.setInterval(null, 1L);
        timers.close();
        assertFalse(timers.hasPendingCallbacks());
        assertTrue(assertThrows(IllegalStateException.class, () -> timers.setImmediate(null)).getMessage().contains("NEKO-1017"));
        assertThrows(IllegalStateException.class, () -> timers.setInterval(null, 1L));
        assertDoesNotThrow(timers::flushReadyCallbacks);
        assertDoesNotThrow(timers::close);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void intervalBacklogHonorsCancellationByTheFirstCallback(boolean cancelInside) throws Exception {
        try (Context context = Context.newBuilder("js").build()) {
            ScriptContextRegistry.bind(context, ScriptType.SERVER);
            try {
                List<String> calls = new ArrayList<>();
                int[] id = new int[1];
                context.getBindings("js").putMember("tick", (ProxyExecutable) args -> {
                    calls.add(ScriptContextRegistry.currentScriptId());
                    if (cancelInside) timers.clearInterval(id[0]);
                    return null;
                });
                ScriptContextRegistry.switchCurrentScriptId(context, "interval.js");
                id[0] = timers.setInterval(context.eval("js", "() => tick()"), 5);
                ScriptContextRegistry.restoreCurrentScriptId(context, null);
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                while (timers.readyCallbackCount() < 3 && System.nanoTime() < deadline) Thread.sleep(1);
                assertTrue(timers.readyCallbackCount() >= 3, "At least three ticks must be queued before flushing");
                timers.flushReadyCallbacks();
                if (cancelInside) assertEquals(List.of("interval.js"), calls);
                else {
                    assertTrue(calls.size() >= 3 && calls.size() <= 256, "A tick must drain a bounded batch");
                    assertTrue(calls.stream().allMatch("interval.js"::equals));
                    timers.clearInterval(id[0]);
                }
                assertFalse(timers.hasPendingCallbacks());
                assertNull(ScriptContextRegistry.currentScriptIdOf(context));
            } finally {
                ScriptContextRegistry.unbind(context);
            }
        }
    }

    @Test
    void closeReportsAnUnterminatedWorkerAndCanRetryAfterItExits() throws Exception {
        var field = NekoNodeTimers.class.getDeclaredField("scheduler");
        field.setAccessible(true);
        var scheduler = (ScheduledExecutorService) field.get(timers);
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        scheduler.execute(() -> {
            entered.countDown();
            while (release.getCount() > 0) {
                try { release.await(); } catch (InterruptedException ignored) { }
            }
        });
        try {
            assertTrue(entered.await(3, TimeUnit.SECONDS));
            assertTrue(assertThrows(IllegalStateException.class, timers::close).getMessage().contains("NEKO-1017"));
            assertFalse(timers.hasPendingCallbacks());
        } finally {
            release.countDown();
            assertTrue(scheduler.awaitTermination(3, TimeUnit.SECONDS));
        }
        assertDoesNotThrow(timers::close);
    }

    /** Registers in a loop until the first {@link IllegalStateException} and returns how many
     * registrations succeeded, which is the effective limit. */
    private int registerUntilRejected(boolean oneShot) {
        int registered = 0;
        for (int i = 0; i < SAFETY_BOUND; i++) {
            try {
                if (oneShot) {
                    timers.setTimeout(null, 60_000L);
                } else {
                    timers.setInterval(null, 60_000L);
                }
                registered++;
            } catch (IllegalStateException e) {
                return registered;
            }
        }
        return registered;
    }
}
