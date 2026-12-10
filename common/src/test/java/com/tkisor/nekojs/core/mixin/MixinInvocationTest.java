package com.tkisor.nekojs.core.mixin;

import graal.graalvm.polyglot.Context;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MixinInvocationTest {
    private static MixinPlan.Hook hook(String descriptor, String at, boolean cancellable) {
        return new MixinPlan.Hook("test:hook", "demo.Target", "sample", descriptor, "INJECT", at, "", -1, -1, cancellable, "SERVER", "SERVER_MAIN", 1, false);
    }
    private static MixinPlan.Hook invokeHook(String descriptor, String invokeTarget, boolean cancellable) {
        return new MixinPlan.Hook("test:invoke", "demo.Target", "sample", descriptor, "INJECT", "INVOKE", invokeTarget, -1, -1, cancellable, "SERVER", "SERVER_MAIN", 1, false);
    }
    private static MixinPlan.Hook modifyArgHook(String descriptor, String at, String invokeTarget, int argIndex) {
        return new MixinPlan.Hook("test:modify", "demo.Target", "sample", descriptor, "MODIFY_ARG", at, invokeTarget, -1, argIndex, false, "SERVER", "SERVER_MAIN", 1, false);
    }
    @Test void controlIsAtomicTypedAndExpiresEvenWhenRetained() {
        try (var context = Context.newBuilder("js").allowAllAccess(true).build()) {
            var event = new MixinInvocation(hook("()F", "RETURN", true), getClass().getClassLoader(), new Object(), new Object[]{1}, 2F);
            context.getBindings("js").putMember("event", event);
            context.eval("js", "event.returnValue = 40; try { event.returnValue = NaN; } catch (_) {}");
            event.accepted();
            assertFalse(event.finish().changed(), "A caught invalid operation invalidates earlier valid writes");
            event.expire();
            assertThrows(RuntimeException.class, () -> context.eval("js", "event.self"));
            var valid = new MixinInvocation(hook("()I", "HEAD", true), getClass().getClassLoader(), null, new Object[0], null);
            valid.putMember("returnValue", context.asValue(12)); valid.accepted();
            assertEquals(new MixinNativeBridge.Decision(true, 12), valid.finish()); valid.expire();
            assertEquals('x', MixinInvocation.convert(context.asValue("x"), "C", getClass().getClassLoader()));
            for (Object number : new Object[]{128, -129, 0.5, Double.POSITIVE_INFINITY}) {
                assertThrows(IllegalArgumentException.class, () -> MixinInvocation.convert(context.asValue(number), "B", getClass().getClassLoader()));
            }
        }
    }
    @Test void cancelIsOnlyForVoidHeadAndObservationCannotMutate() {
        try (var context = Context.newBuilder("js").allowAllAccess(true).build()) {
            var event = new MixinInvocation(hook("()V", "HEAD", true), getClass().getClassLoader(), null, new Object[0], null);
            context.getBindings("js").putMember("event", event); context.eval("js", "event.cancel()"); event.accepted();
            assertTrue(event.finish().changed()); event.expire();
            var observe = new MixinInvocation(hook("()I", "RETURN", false), getClass().getClassLoader(), null, new Object[]{1}, 7);
            context.getBindings("js").putMember("event", observe);
            assertThrows(RuntimeException.class, () -> context.eval("js", "event.returnValue = 9"));
            assertThrows(RuntimeException.class, () -> context.eval("js", "event.cancel()"));
            observe.accepted(); assertFalse(observe.finish().changed()); observe.expire();
        }
    }
    @Test void longBigIntConversionAndBounds() {
        try (var context = Context.newBuilder("js").allowAllAccess(true).build()) {
            ClassLoader loader = getClass().getClassLoader();
            assertEquals(9007199254740993L, MixinInvocation.convert(context.eval("js", "9007199254740993n"), "J", loader));
            assertEquals(Long.MIN_VALUE, MixinInvocation.convert(context.eval("js", "-9223372036854775808n"), "J", loader));
            assertEquals(42L, MixinInvocation.convert(context.asValue(42), "J", loader));
            for (String invalidExpr : new String[]{"9223372036854775808n", "-9223372036854775809n", "0.5", "NaN", "Infinity", "'42'"}) {
                assertThrows(IllegalArgumentException.class,
                        () -> MixinInvocation.convert(context.eval("js", invalidExpr), "J", loader),
                        "Expected rejection for: " + invalidExpr);
            }
            var event = new MixinInvocation(hook("()J", "RETURN", true), loader, null, new Object[0], 0L);
            context.getBindings("js").putMember("event", event);
            context.eval("js", "event.returnValue = 9007199254740993n");
            event.accepted();
            assertEquals(new MixinNativeBridge.Decision(true, 9007199254740993L), event.finish());
            event.expire();
        }
    }
    @Test void invokeHookSupportsCancelAndReturnValue() {
        try (var context = Context.newBuilder("js").allowAllAccess(true).build()) {
            ClassLoader loader = getClass().getClassLoader();
            var cancelEvent = new MixinInvocation(invokeHook("()V", "Ldemo/Other;tick()V", true), loader, null, new Object[0], null);
            context.getBindings("js").putMember("event", cancelEvent);
            context.eval("js", "event.cancel()");
            cancelEvent.accepted();
            assertTrue(cancelEvent.finish().changed());
            cancelEvent.expire();

            var valueEvent = new MixinInvocation(invokeHook("()I", "Ldemo/Other;tick()V", true), loader, null, new Object[0], null);
            context.getBindings("js").putMember("event", valueEvent);
            assertThrows(RuntimeException.class, () -> context.eval("js", "event.cancel()"));
            valueEvent.accepted();
            assertFalse(valueEvent.finish().changed());
            valueEvent.expire();

            var replaceEvent = new MixinInvocation(invokeHook("()I", "Ldemo/Other;tick()V", true), loader, null, new Object[0], null);
            context.getBindings("js").putMember("event", replaceEvent);
            context.eval("js", "event.returnValue = 17");
            replaceEvent.accepted();
            assertEquals(new MixinNativeBridge.Decision(true, 17), replaceEvent.finish());
            replaceEvent.expire();
        }
    }
    @Test void modifyArgInvocationExposesSelfAndTypedValueOnly() {
        try (var context = Context.newBuilder("js").allowAllAccess(true).build()) {
            ClassLoader loader = getClass().getClassLoader();
            Object host = new Object();
            var headEvent = new MixinInvocation(modifyArgHook("(IJ)V", "HEAD", "", 1), loader, host, new Object[0], 10L);
            assertTrue(headEvent.hasMember("self"));
            assertTrue(headEvent.hasMember("value"));
            assertFalse(headEvent.hasMember("args"));
            assertFalse(headEvent.hasMember("returnValue"));
            assertFalse(headEvent.hasMember("cancel"));
            context.getBindings("js").putMember("event", headEvent);
            assertSame(host, context.eval("js", "event.self").asHostObject());
            assertEquals(10L, context.eval("js", "event.value").asLong());
            context.eval("js", "event.value = 9007199254740993n");
            headEvent.accepted();
            assertEquals(new MixinNativeBridge.Decision(true, 9007199254740993L), headEvent.finish());
            headEvent.expire();

            var readOnlySelf = new MixinInvocation(modifyArgHook("(F)V", "INVOKE", "Ldemo/Other;apply(FI)V", 0), loader, host, new Object[0], 1.5F);
            context.getBindings("js").putMember("event", readOnlySelf);
            assertThrows(RuntimeException.class, () -> context.eval("js", "event.self = null"));
            readOnlySelf.accepted();
            assertFalse(readOnlySelf.finish().changed());
            readOnlySelf.expire();
        }
    }
    @Test void descriptorsAndLeaseOwnershipFailClosed() {
        assertEquals("J", MixinPlan.Descriptor.parse("()J").result());
        assertEquals(java.util.List.of("J"), MixinPlan.Descriptor.parse("(J)V").arguments());
        assertEquals(java.util.List.of("[J"), MixinPlan.Descriptor.parse("([J)V").arguments());
        for (String descriptor : new String[]{"()Vextra", "(V)V", "(I"})
            assertThrows(IllegalArgumentException.class, () -> MixinPlan.Descriptor.parse(descriptor));
        var sink = new MixinNativeBridge.Sink() {
            public boolean enabled(String plan, String id) { return true; }
            public MixinNativeBridge.Decision invoke(String plan, String id, Object self, Object[] args, Object original) { throw new IllegalStateException("fixture"); }
        };
        assertFalse(MixinNativeBridge.enabled("none", "none"));
        var old = MixinNativeBridge.attach(sink);
        assertThrows(IllegalStateException.class, () -> MixinNativeBridge.attach(sink));
        assertFalse(MixinNativeBridge.invoke("p", "id", null, null, null).changed()); old.close();
        try (var current = MixinNativeBridge.attach(sink)) {
            old.close(); assertTrue(MixinNativeBridge.enabled("p", "id"));
        }
        assertFalse(MixinNativeBridge.enabled("p", "id"));
    }
}
