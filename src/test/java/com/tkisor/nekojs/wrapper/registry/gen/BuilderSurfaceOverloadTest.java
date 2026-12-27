package com.tkisor.nekojs.wrapper.registry.gen;

import graal.graalvm.polyglot.Context;
import graal.graalvm.polyglot.PolyglotException;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BuilderSurfaceOverloadTest {
    public static final class ExtensionBuilder extends RegistryObjectBuilder<Object> {
        private int invocations;

        ExtensionBuilder() {
            super(Identifier.parse("example:overload"));
        }

        @Override public Object build() { return this; }
        public String pick(int value) { return "number:" + value; }
        public String pick(String value) { return "string:" + value; }
        public CharSequence reverse(String value) { return "string:" + value; }
        public String reverse(int value) { return "number:" + value; }
        public String choose(Object value) { return "fallback"; }
        public String choose(String value) { return "string"; }
        public String choose(int value) { return "int"; }
        public String choose(double value) { return "double"; }
        public String many(String... values) { return "varargs:" + values.length; }
        public String many(int value) { return "int"; }
        public String many(String value) { return "fixed"; }
        public String once(Object value) { invocations++; return "fallback"; }
        public String once(String value) { invocations++; throw new IllegalArgumentException("fixture failure"); }
    }

    @Test
    void bindsCompatibleArgumentsAndInvokesOnlyTheChosenMethod() {
        var builder = new ExtensionBuilder();
        var contract = RegistryBuilderContract.of(ExtensionBuilder.class);
        assertEquals(int.class, contract.member("pick").overloads().getFirst().getParameterTypes()[0]);
        assertEquals(String.class, contract.member("reverse").overloads().getFirst().getParameterTypes()[0]);
        try (var ctx = Context.newBuilder("js").allowAllAccess(true).build()) {
            ctx.getBindings("js").putMember("b", BuilderSurface.of(builder));
            for (var method : new String[]{"pick", "reverse"}) {
                assertEquals("number:40", ctx.eval("js", "b." + method + "(40)").asString());
                assertEquals("string:hello", ctx.eval("js", "b." + method + "('hello')").asString());
            }
            assertThrows(PolyglotException.class, () -> ctx.eval("js", "b.pick(false)"));
            assertEquals("string", ctx.eval("js", "b.choose('40')").asString());
            assertEquals("int", ctx.eval("js", "b.choose(40)").asString());
            assertEquals("double", ctx.eval("js", "b.choose(40.25)").asString());
            assertEquals("fallback", ctx.eval("js", "b.choose(true)").asString());
            assertEquals("fixed", ctx.eval("js", "b.many('x')").asString());
            assertEquals("int", ctx.eval("js", "b.many(40)").asString());
            assertEquals("varargs:2", ctx.eval("js", "b.many('x', 'y')").asString());
            var error = assertThrows(PolyglotException.class, () -> ctx.eval("js", "b.once('x')"));
            assertTrue(error.getMessage().contains("fixture failure"));
            assertEquals(1, builder.invocations);
        }
    }
}
