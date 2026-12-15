package com.tkisor.nekojs.api.event;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.core.lifecycle.ScriptLifecycleGate;
import com.tkisor.nekojs.script.ScriptContextRegistry;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import graal.graalvm.polyglot.Context;
import graal.graalvm.polyglot.Value;
import graal.graalvm.polyglot.proxy.ProxyExecutable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EventBusJSCollectionDispatchTest {
    private Context context;
    private final List<String> delivered = new ArrayList<>();
    private final List<Throwable> reported = new ArrayList<>();

    @BeforeAll
    static void initializePlatform() {
        TestPlatformInit.ensureInitialized();
    }

    @BeforeEach
    void setUp() {
        context = newContext();
        context.getBindings("js").putMember("delivered", delivered);
        ScriptErrorReporter.set((type, kind, failure) -> reported.add(failure));
    }

    @AfterEach
    void tearDown() {
        Thread.interrupted();
        ScriptErrorReporter.set(ScriptErrorReporter.Reporter.NOOP);
        ScriptContextRegistry.unbind(context);
        context.close();
    }

    @ParameterizedTest
    @CsvSource({"false,false", "true,false", "false,true", "true,true"})
    void nestedNormalCallbacksContinueAndOuterCollectionRemainsStrict(boolean cancellable, boolean keyed) {
        EventBusJS<String, String> bus = newBus(cancellable, keyed);
        context.getBindings("js").putMember("nestedPost", (ProxyExecutable) arguments ->
                keyed ? bus.post("nested", "route") : bus.post("nested"));
        register(bus, keyed, """
                event => {
                    if (event === 'collection') {
                        nestedPost();
                        delivered.add('outer-resumed');
                    }
                }
                """);
        register(bus, keyed, """
                event => {
                    if (event === 'nested') throw new Error('nested fixture failure');
                    if (event === 'collection') {
                        delivered.add('strict-failure');
                        throw new Error('collection fixture failure');
                    }
                }
                """);
        register(bus, keyed, "event => { delivered.add(event + '-tail'); return false; }");

        RuntimeException failure = assertThrows(RuntimeException.class,
                () -> bus.postForCollection("collection"));
        assertTrue(failure.getMessage().contains("collection fixture failure"));
        assertEquals(List.of("nested-tail", "outer-resumed", "strict-failure"), delivered);
        assertEquals(1, reported.size(), "only the nested normal failure is reported by the bus");

        assertFalse(keyed ? bus.post("nested", "route") : bus.post("nested"));
        assertEquals("nested-tail", delivered.getLast());
        assertEquals(2, reported.size(), "normal mode is restored after collection aborts");
    }

    @ParameterizedTest
    @CsvSource({"false", "true"})
    void dispatchBusUnkeyedPostAlsoIsolatesNestedNormalDispatch(boolean cancellable) {
        EventBusJS<String, String> bus = newBus(cancellable, true);
        context.getBindings("js").putMember("nestedPost", (ProxyExecutable) arguments -> bus.post("nested"));
        register(bus, true, """
                event => {
                    if (event === 'collection') nestedPost();
                    if (event === 'nested') throw new Error('nested fixture failure');
                }
                """);
        register(bus, true, "event => { delivered.add(event + '-tail'); return false; }");

        assertFalse(bus.postForCollection("collection"));
        assertEquals(List.of("nested-tail", "collection-tail"), delivered);
        assertEquals(1, reported.size());
    }

    @ParameterizedTest
    @CsvSource({"false,false,normal", "true,false,cancellable", "false,true,dispatch", "true,true,dispatchCancellable"})
    void filteredCallbacksRestoreSourceAndReportFailuresOnce(boolean cancellable, boolean keyed, String mode) {
        EventBusJS<String, String> bus = newBus(cancellable, keyed);
        List<String> diagnostics = new ArrayList<>();
        ScriptErrorReporter.set((type, kind, failure) -> diagnostics.add(kind));
        ScriptContextRegistry.switchCurrentScriptId(context, "pack/owner.js");
        context.getBindings("js").putMember("sourceId", (ProxyExecutable) arguments ->
                ScriptContextRegistry.currentScriptIdOf(context));
        Value listener = context.eval("js", """
                event => {
                    delivered.add(sourceId());
                    if (event === 'callback') throw new Error('callback failed');
                    return event === 'cancel' ? true : 'true';
                }
                """);
        Value[] args = keyed ? new Value[]{context.asValue("route"), listener} : new Value[]{listener};
        bus.executeFiltered(args, event -> {
            if ("filter".equals(event)) throw new IllegalStateException("filter failed");
            return !"skip".equals(event);
        });
        ScriptContextRegistry.switchCurrentScriptId(context, "caller.js");

        assertTrue(bus.postChecked("skip"));
        assertFalse(bus.postChecked("filter"));
        assertTrue(delivered.isEmpty());
        assertFalse(bus.postChecked("callback"));
        assertEquals("caller.js", ScriptContextRegistry.currentScriptIdOf(context));
        assertFalse(bus.post("string"));
        assertEquals(cancellable, bus.post("cancel"));
        assertEquals(List.of("pack/owner.js", "pack/owner.js", "pack/owner.js"), delivered);
        assertEquals("caller.js", ScriptContextRegistry.currentScriptIdOf(context));
        String expected = "event mode=" + mode + " bus=java.lang.String event=java.lang.String"
                + " script=pack/owner.js thread=" + Thread.currentThread().getName() + (keyed ? " key=route" : "");
        assertEquals(List.of(expected, expected), diagnostics);
    }

    @ParameterizedTest
    @CsvSource({"false,false", "true,false", "false,true", "true,true"})
    void pendingCallbacksRestoreNestedOwnersAfterFailureAndPreserveCancellation(boolean cancellable, boolean keyed) {
        var outer = newBus(cancellable, keyed);
        var inner = newBus(cancellable, keyed);
        var derived = newBus(false, false);
        List<String> errors = new ArrayList<>();
        ScriptErrorReporter.set((type, kind, failure) -> errors.add(kind));
        List<Object> tokens = new ArrayList<>();
        context.getBindings("js").putMember("observe", (ProxyExecutable) args -> {
            tokens.add(ScriptLifecycleGate.callbackToken());
            delivered.add(ScriptContextRegistry.currentScriptId());
            return null;
        });
        context.getBindings("js").putMember("derive", derived);
        context.getBindings("js").putMember("nested", (ProxyExecutable) args ->
                keyed ? inner.post("inner", "route") : inner.post("inner"));
        Value key = keyed ? context.eval("js", "'route'") : null;
        var first = new EventBusJS.PendingListener(outer, (byte) 0, context.eval("js", """
                () => {
                    observe();
                    if (nested()) throw new Error('Failure unexpectedly cancelled the event');
                    observe();
                    derive(() => observe());
                    return true;
                }
                """), key, ScriptType.SERVER, "a.js");
        var second = new EventBusJS.PendingListener(inner, (byte) 0, context.eval("js", """
                () => { observe(); throw new Error('Nested listener failure'); }
                """), key, ScriptType.SERVER, "b.js");
        ScriptContextRegistry.switchCurrentScriptId(context, "caller.js");
        first.prepareForActivation();
        second.prepareForActivation();
        first.activate();
        second.activate();

        assertEquals(cancellable, keyed ? outer.post("outer", "route") : outer.post("outer"));
        assertEquals(List.of("a.js", "b.js", "a.js"), delivered);
        assertTrue(tokens.get(0) != null && tokens.get(0) != tokens.get(1));
        assertSame(tokens.get(0), tokens.get(2));
        assertFalse(ScriptLifecycleGate.isInCallback());
        assertEquals("caller.js", ScriptContextRegistry.currentScriptIdOf(context));
        assertNull(ScriptContextRegistry.currentScriptId(), "No guest Context is entered on the host");
        assertEquals(1, errors.size());
        assertTrue(errors.getFirst().contains("script=b.js"));
        derived.post("derived");
        assertEquals(List.of("a.js", "b.js", "a.js", "a.js"), delivered);
        derived.clearTokens(ScriptType.SERVER, "a.js");
        assertFalse(derived.hasListeners());
    }

    @Test
    void individualRollbackAndLegacyRemountKeepSiblingRegistrations() {
        var bus = newBus(false, false);
        var first = new EventBusJS.PendingListener(bus, (byte) 0,
                context.eval("js", "() => delivered.add('first')"), null, ScriptType.SERVER, "shared.js");
        var second = new EventBusJS.PendingListener(bus, (byte) 0,
                context.eval("js", "() => delivered.add('second')"), null, ScriptType.SERVER, "shared.js");
        first.executeForCollection("candidate");
        assertFalse(bus.hasListeners(), "Collecting a candidate must not mount it");
        first.activate();
        second.activate();
        first.deactivate();
        first.deactivate();
        bus.post("sibling");
        first.activate();
        bus.post("remounted");
        assertEquals(List.of("first", "second", "second", "first"), delivered);

        ScriptContextRegistry.closeScope(context, "shared.js");
        assertFalse(bus.hasListeners());
        ScriptContextRegistry.switchCurrentScriptId(context, "shared.js");
        register(bus, false, "() => delivered.add('replacement')");
        first.executeForCollection("expired");
        first.activate();
        second.deactivate();
        bus.post("after-reload");
        assertEquals(List.of("first", "second", "second", "first", "replacement"), delivered);
    }

    @Test
    void removingAndRemountingDuringPostDoesNotReviveTheOldSnapshot() {
        var bus = newBus(false, false);
        var pending = new EventBusJS.PendingListener(bus, (byte) 0,
                context.eval("js", "event => delivered.add(event)"), null, ScriptType.SERVER, "remount.js");
        bus.bus().listen(event -> {
            if (event.equals("old")) {
                pending.deactivate();
                pending.activate();
            }
        });
        pending.activate();
        bus.post("old");
        bus.post("new");
        assertEquals(List.of("new"), delivered);
    }

    @Test
    void nestedCollectionFailureDoesNotMakeTheEnclosingNormalDispatchStrict() {
        EventBusJS<String, String> bus = newBus(false, false);
        context.getBindings("js").putMember("nestedCollection", (ProxyExecutable) arguments ->
                bus.postForCollection("collection"));
        register(bus, false, """
                event => {
                    if (event === 'normal') nestedCollection();
                    if (event === 'collection') throw new Error('collection fixture failure');
                }
                """);
        register(bus, false, "event => { delivered.add(event + '-tail'); }");

        assertFalse(bus.post("normal"));
        assertEquals(List.of("normal-tail"), delivered);
        assertEquals(1, reported.size());
    }

    @ParameterizedTest
    @CsvSource({"false,false", "true,false", "false,true", "true,true"})
    void closedGuestContextAbortsCollectionButNormalDispatchContinues(boolean cancellable, boolean keyed) {
        EventBusJS<String, String> bus = newBus(cancellable, keyed);
        Context closed = newContext();
        try {
            Value callback = closed.eval("js", "event => false");
            if (keyed) bus.execute(closed.eval("js", "'route'"), callback);
            else bus.execute(callback);
            // Simulate unexpected guest termination, not orderly unbind (which unregisters listeners).
            closed.close();
            register(bus, keyed, "event => { delivered.add(event + '-tail'); return false; }");

            assertFalse(keyed ? bus.post("normal", "route") : bus.post("normal"));
            assertEquals(List.of("normal-tail"), delivered);
            assertEquals(1, reported.size());
            assertThrows(RuntimeException.class, () -> bus.postForCollection("collection"));
            assertEquals(List.of("normal-tail"), delivered, "strict collection cannot skip a closed listener");
            assertEquals(1, reported.size(), "collection failure belongs to its batch owner");
        } finally {
            ScriptContextRegistry.unbind(closed);
            closed.close();
        }
    }

    @Test
    void fatalErrorsEscapeBothModesAndRestoreDispatchState() {
        EventBusJS<String, String> bus = newBus(false, false);
        AssertionError fatal = new AssertionError("fatal fixture failure");
        bus.bus().listen(event -> {
            if (event.equals("fatal")) throw fatal;
        });
        register(bus, false, """
                event => {
                    if (event === 'normal-failure') throw new Error('normal fixture failure');
                }
                """);
        register(bus, false, "event => { delivered.add(event + '-tail'); }");

        assertSame(fatal, assertThrows(AssertionError.class, () -> bus.postForCollection("fatal")));
        assertSame(fatal, assertThrows(AssertionError.class, () -> bus.post("fatal")));
        assertFalse(bus.post("normal-failure"));
        assertEquals(List.of("normal-failure-tail"), delivered);
        assertEquals(1, reported.size());
    }

    @ParameterizedTest
    @CsvSource({"false,false", "true,false", "false,true", "true,true"})
    void graalHostErrorsEscapeWithoutBeingConvertedToCollectionSuccess(boolean cancellable, boolean keyed) {
        EventBusJS<String, String> bus = newBus(cancellable, keyed);
        AssertionError fatal = new AssertionError("host fatal fixture failure");
        context.getBindings("js").putMember("fatalHost", (ProxyExecutable) arguments -> {
            throw fatal;
        });
        register(bus, keyed, "event => { fatalHost(); }");
        register(bus, keyed, "event => { delivered.add(event + '-tail'); return false; }");

        assertSame(fatal, assertThrows(AssertionError.class, () -> bus.postForCollection("collection")));
        assertSame(fatal, assertThrows(AssertionError.class,
                () -> { if (keyed) bus.post("normal", "route"); else bus.post("normal"); }));
        assertTrue(delivered.isEmpty());
        assertTrue(reported.isEmpty());
    }

    @Test
    void hostInterruptIsPreservedWhileNormalCallbacksContinueAndCollectionAborts() {
        EventBusJS<String, String> bus = newBus(false, false);
        context.getBindings("js").putMember("interruption", new InterruptingHost());
        register(bus, false, "event => { interruption.fail(); }");
        register(bus, false, "event => { delivered.add(event + '-tail'); }");

        try {
            assertFalse(bus.post("normal"));
            assertTrue(Thread.currentThread().isInterrupted());
            assertEquals(List.of("normal-tail"), delivered);
            assertEquals(1, reported.size());
            Thread.interrupted();
            assertThrows(RuntimeException.class, () -> bus.postForCollection("collection"));
            assertTrue(Thread.currentThread().isInterrupted());
            assertEquals(List.of("normal-tail"), delivered);
            assertEquals(1, reported.size());
        } finally {
            Thread.interrupted();
        }
    }

    public static final class InterruptingHost {
        public void fail() throws InterruptedException {
            throw new InterruptedException("interrupt fixture failure");
        }
    }

    private static Context newContext() {
        Context created = Context.newBuilder("js").allowAllAccess(true).build();
        ScriptContextRegistry.bind(created, ScriptType.SERVER);
        return created;
    }

    private static EventBusJS<String, String> newBus(boolean cancellable, boolean keyed) {
        return EventBusJS.of(String.class, cancellable,
                keyed ? DispatchKey.of(String.class, event -> "route") : null);
    }

    private void register(EventBusJS<String, String> bus, boolean keyed, String source) {
        Value callback = context.eval("js", source);
        if (keyed) bus.execute(context.eval("js", "'route'"), callback);
        else bus.execute(callback);
    }
}
