package com.tkisor.nekojs.core.mixin;

import graal.graalvm.polyglot.Context;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MixinInvocationTest {
    private static MixinPlan.Hook hook(String descriptor, String at, boolean cancellable) {
        return new MixinPlan.Hook("test:hook", "demo.Target", "sample", descriptor, "INJECT", at, "", "", "", -1, -1, "", "", false, false, cancellable, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
    }
    private static MixinPlan.Hook invokeHook(String descriptor, String invokeTarget, boolean cancellable) {
        return new MixinPlan.Hook("test:invoke", "demo.Target", "sample", descriptor, "INJECT", "INVOKE", invokeTarget, "", "", -1, -1, "", "", false, false, cancellable, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
    }
    private static MixinPlan.Hook fieldHook(String descriptor, String fieldTarget, String fieldOpcode, boolean cancellable) {
        return new MixinPlan.Hook("test:field", "demo.Target", "sample", descriptor, "INJECT", "FIELD", fieldTarget, "BEFORE", fieldOpcode, -1, -1, "", "", false, false, cancellable, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
    }
    private static MixinPlan.Hook modifyArgHook(String descriptor, String at, String invokeTarget, int argIndex) {
        return new MixinPlan.Hook("test:modify", "demo.Target", "sample", descriptor, "MODIFY_ARG", at, invokeTarget, "", "", -1, argIndex, "", "", false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
    }
    private static MixinPlan.Hook modifyConstantHook(String constantType, String constantValue) {
        return new MixinPlan.Hook("test:constant", "demo.Target", "sample", "()V", "MODIFY_CONSTANT", "CONSTANT", "", "", "", -1, -1, constantType, constantValue, false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
    }
    private static MixinPlan.Hook redirectHook(String invokeTarget, boolean invokeStatic) {
        return new MixinPlan.Hook("test:redirect", "demo.Target", "sample", "()V", "REDIRECT", "INVOKE", invokeTarget, "", "", -1, -1, "", "", invokeStatic, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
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
    @Test void tailDisallowsCancelAndFieldSupportsCancelAndReturnValue() {
        try (var context = Context.newBuilder("js").allowAllAccess(true).build()) {
            ClassLoader loader = getClass().getClassLoader();
            var tailVoid = new MixinInvocation(hook("()V", "TAIL", true), loader, null, new Object[0], null);
            context.getBindings("js").putMember("event", tailVoid);
            assertThrows(RuntimeException.class, () -> context.eval("js", "event.cancel()"));
            tailVoid.accepted();
            assertFalse(tailVoid.finish().changed());
            tailVoid.expire();

            var tailReturn = new MixinInvocation(hook("()I", "TAIL", true), loader, null, new Object[0], 3);
            context.getBindings("js").putMember("event", tailReturn);
            context.eval("js", "event.returnValue = 9");
            tailReturn.accepted();
            assertEquals(new MixinNativeBridge.Decision(true, 9), tailReturn.finish());
            tailReturn.expire();

            var fieldCancel = new MixinInvocation(fieldHook("()V", "Ldemo/Target;hp:I", "GETFIELD", true), loader, null, new Object[0], null);
            context.getBindings("js").putMember("event", fieldCancel);
            context.eval("js", "event.cancel()");
            fieldCancel.accepted();
            assertTrue(fieldCancel.finish().changed());
            fieldCancel.expire();

            var fieldReturn = new MixinInvocation(fieldHook("()I", "Ldemo/Target;hp:I", "PUTFIELD", true), loader, null, new Object[0], null);
            context.getBindings("js").putMember("event", fieldReturn);
            assertThrows(RuntimeException.class, () -> context.eval("js", "event.cancel()"));
            fieldReturn.accepted();
            assertFalse(fieldReturn.finish().changed());
            fieldReturn.expire();
        }
    }
    @Test void modifyConstantReplacesIntLongAndStringValues() {
        try (var context = Context.newBuilder("js").allowAllAccess(true).build()) {
            ClassLoader loader = getClass().getClassLoader();
            Object host = new Object();

            var intEvent = new MixinInvocation(modifyConstantHook("I", "10"), loader, host, new Object[0], 10);
            assertTrue(intEvent.hasMember("self"));
            assertTrue(intEvent.hasMember("value"));
            assertFalse(intEvent.hasMember("args"));
            assertFalse(intEvent.hasMember("target"));
            assertFalse(intEvent.hasMember("returnValue"));
            assertFalse(intEvent.hasMember("cancel"));
            context.getBindings("js").putMember("event", intEvent);
            assertSame(host, context.eval("js", "event.self").asHostObject());
            assertEquals(10, context.eval("js", "event.value").asInt());
            context.eval("js", "event.value = 42");
            intEvent.accepted();
            assertEquals(new MixinNativeBridge.Decision(true, 42), intEvent.finish());
            intEvent.expire();

            var longEvent = new MixinInvocation(modifyConstantHook("J", "100"), loader, host, new Object[0], 100L);
            context.getBindings("js").putMember("event", longEvent);
            context.eval("js", "event.value = 9007199254740993n");
            longEvent.accepted();
            assertEquals(new MixinNativeBridge.Decision(true, 9007199254740993L), longEvent.finish());
            longEvent.expire();

            var strEvent = new MixinInvocation(modifyConstantHook("Ljava/lang/String;", "hello"), loader, host, new Object[0], "hello");
            context.getBindings("js").putMember("event", strEvent);
            assertEquals("hello", context.eval("js", "event.value").asString());
            context.eval("js", "event.value = 'world'");
            strEvent.accepted();
            assertEquals(new MixinNativeBridge.Decision(true, "world"), strEvent.finish());
            strEvent.expire();
        }
    }
    @Test void redirectInvocationExposesTargetArgsAndEnforcesVoidVsNonVoid() {
        try (var context = Context.newBuilder("js").allowAllAccess(true).build()) {
            ClassLoader loader = getClass().getClassLoader();
            Object host = new Object();
            Object callee = new Object();

            var nonVoid = new MixinInvocation(redirectHook("Ldemo/Other;compute(I)I", false), loader, host, new Object[]{7}, callee);
            assertTrue(nonVoid.hasMember("self"));
            assertTrue(nonVoid.hasMember("target"));
            assertTrue(nonVoid.hasMember("args"));
            assertTrue(nonVoid.hasMember("returnValue"));
            assertTrue(nonVoid.hasMember("cancel"));
            assertFalse(nonVoid.hasMember("value"));
            context.getBindings("js").putMember("event", nonVoid);
            assertSame(host, context.eval("js", "event.self").asHostObject());
            assertSame(callee, context.eval("js", "event.target").asHostObject());
            assertEquals(7, context.eval("js", "event.args[0]").asInt());
            assertTrue(context.eval("js", "event.returnValue").isNull());
            context.eval("js", "event.returnValue = event.args[0] + 10");
            nonVoid.accepted();
            assertEquals(new MixinNativeBridge.Decision(true, 17), nonVoid.finish());
            nonVoid.expire();
            assertThrows(RuntimeException.class, () -> context.eval("js", "event.target"));

            var nonVoidCancelRejected = new MixinInvocation(redirectHook("Ldemo/Other;compute(I)I", false), loader, host, new Object[]{7}, callee);
            context.getBindings("js").putMember("event", nonVoidCancelRejected);
            assertThrows(RuntimeException.class, () -> context.eval("js", "event.cancel()"));
            nonVoidCancelRejected.accepted();
            assertFalse(nonVoidCancelRejected.finish().changed());
            nonVoidCancelRejected.expire();

            var voidCancel = new MixinInvocation(redirectHook("Ldemo/Other;ping()V", true), loader, host, new Object[0], null);
            context.getBindings("js").putMember("event", voidCancel);
            context.eval("js", "event.cancel()");
            voidCancel.accepted();
            assertEquals(new MixinNativeBridge.Decision(true, null), voidCancel.finish());
            voidCancel.expire();

            var voidReturnRejected = new MixinInvocation(redirectHook("Ldemo/Other;ping()V", false), loader, host, new Object[0], callee);
            context.getBindings("js").putMember("event", voidReturnRejected);
            assertThrows(RuntimeException.class, () -> context.eval("js", "event.returnValue = 1"));
            voidReturnRejected.accepted();
            assertFalse(voidReturnRejected.finish().changed());
            voidReturnRejected.expire();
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
