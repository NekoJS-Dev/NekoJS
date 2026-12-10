package com.tkisor.nekojs.probe.backend.typescript;

import org.junit.jupiter.api.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.lang.invoke.VarHandle;
import javax.security.auth.Subject;
import static org.junit.jupiter.api.Assertions.*;

class MixinDeclarationDeclarationsTest {
    private static boolean initialized;
    interface Generic<T> { T value(); }
    abstract static class Target implements Generic<String> {
        static { initialized = true; }
        public String value() { return "example"; }
        public int count(int n, boolean flag) { return n; }
        public static void reset() {}
        public abstract void abstractMethod();
        public native void nativeMethod();
        public long withheld() { return 0L; }
        public void withheldArray(long[][] values) {}
    }

    @Test void emitsExactDeclaredSelectorsWithoutInitializingTargets() throws Exception {
        var warnings = new ArrayList<String>();
        String text = MixinDeclarationDeclarations.render(List.of(Target.class), warnings);
        assertFalse(initialized, "Probe must not initialize targets");
        assertTrue(warnings.isEmpty());
        assertTrue(text.contains("<init>()V"));
        assertTrue(text.contains("count(IZ)I"));
        assertTrue(text.contains("value()Ljava/lang/String;"));
        assertTrue(text.contains("reset()V"));
        assertTrue(text.contains("withheld()J"));
        assertTrue(text.contains("withheldArray([[J)V"));
        for (String excluded : List.of("<clinit>", "abstractMethod", "nativeMethod", "value()Ljava/lang/Object;")) {
            assertFalse(text.contains(excluded), excluded);
        }
        assertEquals(text, MixinDeclarationDeclarations.render(List.of(Target.class, Target.class), warnings));
        assertTrue(MixinDeclarationDeclarations.render(List.of(), warnings).contains("declare module"));
        Path out = Path.of("build/probe-ts-mixin-declarations");
        Files.createDirectories(out);
        Files.writeString(out.resolve("mixin.d.ts"), text);
        Files.writeString(out.resolve("tsconfig.json"), """
                {"compilerOptions":{"strict":true,"noEmit":true,"target":"ES2022","types":[]},
                 "files":["mixin.d.ts","exercise.ts"]}
                """);
        Files.writeString(out.resolve("exercise.ts"), """
                import { Mixin } from "nekojs/mixin";
                Mixin.target("%s", target => {
                    target.inject("count(IZ)I", "example:count", build => {
                        build.at = "RETURN";
                        build.cancellable = true;
                        build.scriptType = "SERVER";
                        build.thread = "SERVER_MAIN";
                        build.require = 1;
                        build.staticMethod = false;
                        build.priority = 1000;
                        // @ts-expect-error Unsupported injection point.
                        build.at = "CONSTANT";
                        // @ts-expect-error Exactly one target is required.
                        build.require = 0;
                        // @ts-expect-error Unknown builder property.
                        build.remap = true;
                    });
                    target.inject("<init>()V", "example:ctor_tail", build => {
                        build.at = "TAIL";
                    });
                    target.inject("count(IZ)I", "example:invoke", build => {
                        build.at = "INVOKE";
                        build.target = "Ldemo/Helper;tick()V";
                        build.shift = "AFTER";
                        build.ordinal = 0;
                        build.cancellable = true;
                    });
                    target.inject("count(IZ)I", "example:field", build => {
                        build.at = "FIELD";
                        build.target = "Ldemo/Helper;limit:I";
                        build.shift = "BEFORE";
                        build.opcode = "GETFIELD";
                        build.ordinal = 0;
                        build.priority = 900;
                    });
                    target.modifyArg("count(IZ)I", "example:modify_arg", build => {
                        build.at = "HEAD";
                        build.index = 0;
                        build.scriptType = "SERVER";
                        build.thread = "SERVER_MAIN";
                        build.require = 1;
                        build.staticMethod = false;
                        build.priority = 1100;
                    });
                    target.modifyArg("count(IZ)I", "example:modify_invoke_arg", build => {
                        build.at = "INVOKE";
                        build.target = "Ldemo/Helper;scale(I)I";
                        build.ordinal = 0;
                        build.index = 0;
                        // @ts-expect-error RETURN is unsupported for modifyArg.
                        build.at = "RETURN";
                        // @ts-expect-error modifyArg hooks are not cancellable.
                        build.cancellable = true;
                    });
                    target.modifyConstant("count(IZ)I", "example:modify_constant", build => {
                        build.intValue = 42;
                        build.longValue = 42n;
                        build.floatValue = 1.5;
                        build.doubleValue = 2.5;
                        build.stringValue = "hello";
                        build.ordinal = 0;
                        build.scriptType = "SERVER";
                        build.thread = "SERVER_MAIN";
                        build.require = 1;
                        build.staticMethod = false;
                        build.priority = 1000;
                        // @ts-expect-error modifyConstant hooks are not cancellable.
                        build.cancellable = true;
                    });
                    target.redirect("count(IZ)I", "example:redirect", build => {
                        build.target = "Ldemo/Helper;scale(I)I";
                        build.ordinal = 0;
                        build.invokeStatic = false;
                        build.invokeInterface = false;
                        build.scriptType = "SERVER";
                        build.thread = "SERVER_MAIN";
                        build.require = 1;
                        build.staticMethod = false;
                        build.priority = 1000;
                        // @ts-expect-error redirect hooks are not cancellable.
                        build.cancellable = true;
                    });
                    target.inject("withheld()J", "example:long", build => {});
                    // @ts-expect-error Exact descriptor, not a method name.
                    target.inject("count", "example:bad", build => {});
                    // @ts-expect-error The known target has no such descriptor.
                    target.inject("count(I)I", "example:bad", build => {});
                    // @ts-expect-error Native and abstract methods are excluded.
                    target.inject("nativeMethod()V", "example:bad", build => {});
                    // @ts-expect-error Namespaced hook ID required.
                    target.inject("reset()V", "invalid", build => {});
                    // @ts-expect-error Builders must be synchronous.
                    target.inject("reset()V", "example:async", async build => {});
                });
                Mixin.target("unscanned.Target", target => {
                    target.inject("method()V", "example:unknown", build => {});
                    // @ts-expect-error Even unscanned selectors need a descriptor shape.
                    target.inject("method", "example:bad", build => {});
                });
                // @ts-expect-error No runtime subscriptions in the declaration sandbox.
                MixinEvents.inject("example:count", event => {});
                // @ts-expect-error No ordinary globals in the declaration sandbox.
                ServerEvents.started(event => {});
                // @ts-expect-error Target callbacks must be synchronous.
                Mixin.target("unscanned.Target", async target => {});
                """.formatted(Target.class.getName()));
    }

    @Test void omitsJdkRuntimeClassesFromSuggestedTargets() {
        var warnings = new ArrayList<String>();
        String text = MixinDeclarationDeclarations.render(List.of(
                String.class,
                VarHandle.AccessMode.class,
                Subject.class,
                Target.class), warnings);
        assertTrue(warnings.isEmpty(), warnings::toString);
        assertTrue(text.contains('"' + Target.class.getName() + '"'), text);
        assertFalse(text.contains("\"java.lang.String\""), text);
        assertFalse(text.contains("\"java.lang.invoke.VarHandle$AccessMode\""), text);
        assertFalse(text.contains("\"javax.security.auth.Subject\""), text);
    }
}
