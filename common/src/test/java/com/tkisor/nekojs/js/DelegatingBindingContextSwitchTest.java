package com.tkisor.nekojs.js;

import graal.graalvm.polyglot.Context;
import graal.graalvm.polyglot.HostAccess;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/// A reused binding must resolve its value in the new context after the previous context closes.
class DelegatingBindingContextSwitchTest {

    public static class Helper {
        public String help() {
            return "ok";
        }
    }

    @Test
    void valueCacheRebindsAcrossContextSwitch() {
        DelegatingBinding binding = new DelegatingBinding(new Helper(), Helper.class, Set.of("help"));

        try (Context first = Context.newBuilder().allowHostAccess(HostAccess.ALL).build()) {
            first.getBindings("js").putMember("b", binding);
            assertEquals("ok", first.eval("js", "b.help()").asString());
        }

        try (Context second = Context.newBuilder().allowHostAccess(HostAccess.ALL).build()) {
            second.getBindings("js").putMember("b", binding);
            assertEquals("ok", second.eval("js", "b.help()").asString());
        }
    }
}
