package com.tkisor.nekojs.core.mixin;

import com.tkisor.nekojs.api.event.EventBusJS;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

class MixinRuntimeTest {
    private static final String PLAN_HASH = "a".repeat(64);
    private static final MixinPlan.Profile PROFILE = new MixinPlan.Profile("26.1.2", "neoforge", "26.1.2.71", "runtime", "client");

    private static MixinPlan samplePlan(String hookId) {
        var hook = new MixinPlan.Hook(
                hookId, "demo.Target", "sample", "()V", "INJECT", "HEAD",
                "", "", "", -1, -1, "", "",
                false, false, true, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY
        );
        return new MixinPlan(MixinPlan.ABI, PROFILE, PLAN_HASH, List.of(hook));
    }

    @SuppressWarnings("unchecked")
    private static void attachDirectListener(MixinRuntime runtime, String hookId, Consumer<MixinInvocation> listener) throws Exception {
        Field slotsField = MixinRuntime.class.getDeclaredField("slots");
        slotsField.setAccessible(true);
        Map<String, ?> slots = (Map<String, ?>) slotsField.get(runtime);
        Object slot = slots.get(hookId);
        assertNotNull(slot, "Expected installed slot for " + hookId);
        var busMethod = slot.getClass().getDeclaredMethod("bus");
        busMethod.setAccessible(true);
        EventBusJS<MixinInvocation, Void> bus = (EventBusJS<MixinInvocation, Void>) busMethod.invoke(slot);
        bus.bus().listen(listener);
    }

    @SuppressWarnings("unchecked")
    private static Set<String> currentThreadEntered(MixinRuntime runtime) throws Exception {
        Field enteredField = MixinRuntime.class.getDeclaredField("entered");
        enteredField.setAccessible(true);
        ThreadLocal<Set<String>> entered = (ThreadLocal<Set<String>>) enteredField.get(runtime);
        return entered.get();
    }

    @Test
    void invokeSurvivesCloseDuringGateCheckWithoutLeakingThreadLocal() throws Exception {
        var runtime = new MixinRuntime(null, getClass().getClassLoader());
        var closedOnce = new AtomicBoolean(false);
        runtime.install(List.of(samplePlan("test:race")), PROFILE, thread -> {
            if (closedOnce.compareAndSet(false, true)) {
                runtime.close();
            }
            return true;
        });
        attachDirectListener(runtime, "test:race", MixinInvocation::accepted);

        MixinNativeBridge.Decision decision = assertDoesNotThrow(
                () -> runtime.invoke(PLAN_HASH, "test:race", null, new Object[0], null)
        );
        assertNotNull(decision);
        assertNull(currentThreadEntered(runtime), "ThreadLocal entered set must be cleared after invoke()");
        assertFalse(runtime.enabled(PLAN_HASH, "test:race"));
        assertNull(currentThreadEntered(runtime), "enabled() must not allocate or leak ThreadLocal state");
    }

    @Test
    void concurrentInvokeAndCloseNeverThrowsOrLeaksThreadLocal() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Throwable> failures = new CopyOnWriteArrayList<>();
            for (int round = 0; round < 25; round++) {
                var runtime = new MixinRuntime(null, getClass().getClassLoader());
                runtime.install(List.of(samplePlan("test:concurrent")), PROFILE, thread -> true);
                attachDirectListener(runtime, "test:concurrent", MixinInvocation::accepted);

                CountDownLatch start = new CountDownLatch(1);
                CountDownLatch done = new CountDownLatch(4);
                for (int t = 0; t < 3; t++) {
                    pool.submit(() -> {
                        try {
                            start.await();
                            for (int i = 0; i < 40; i++) {
                                runtime.invoke(PLAN_HASH, "test:concurrent", null, new Object[0], null);
                                if (currentThreadEntered(runtime) != null) {
                                    failures.add(new AssertionError("Leaked ThreadLocal entered set on worker thread"));
                                    break;
                                }
                            }
                        } catch (Throwable failure) {
                            failures.add(failure);
                        } finally {
                            done.countDown();
                        }
                    });
                }
                pool.submit(() -> {
                    try {
                        start.await();
                        runtime.close();
                    } catch (Throwable failure) {
                        failures.add(failure);
                    } finally {
                        done.countDown();
                    }
                });
                start.countDown();
                assertTrue(done.await(10, TimeUnit.SECONDS), "Concurrent invoke/close timed out");
                runtime.close();
            }
            assertTrue(failures.isEmpty(), () -> "Unexpected concurrent failures: " + failures);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void nativeBridgeFailsOpenAndRateLimitsFailureReports() {
        var sink = new MixinNativeBridge.Sink() {
            @Override public boolean enabled(String plan, String id) {
                throw new IllegalStateException("boom-enabled");
            }
            @Override public MixinNativeBridge.Decision invoke(String plan, String id, Object self, Object[] args, Object original) {
                throw new IllegalStateException("boom-invoke");
            }
        };
        PrintStream originalErr = System.err;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        try (var lease = MixinNativeBridge.attach(sink)) {
            System.setErr(new PrintStream(captured, true, StandardCharsets.UTF_8));
            for (int i = 0; i < 10; i++) {
                assertFalse(MixinNativeBridge.enabled("p", "test:bridge"));
                assertEquals(MixinNativeBridge.Decision.PASS, MixinNativeBridge.invoke("p", "test:bridge", null, null, null));
            }
        } finally {
            System.setErr(originalErr);
        }
        String output = captured.toString(StandardCharsets.UTF_8);
        long enabledWarnings = output.lines().filter(line -> line.contains("enabled failed for hook=test:bridge")).count();
        long invokeWarnings = output.lines().filter(line -> line.contains("invoke failed for hook=test:bridge")).count();
        assertEquals(1, enabledWarnings, "Repeated enabled failures should be deduplicated");
        assertEquals(1, invokeWarnings, "Repeated invoke failures should be deduplicated");
    }
}
