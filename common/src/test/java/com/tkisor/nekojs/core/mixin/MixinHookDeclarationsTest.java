package com.tkisor.nekojs.core.mixin;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.probe.backend.typescript.MixinHookDeclarations;
import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class MixinHookDeclarationsTest {
    @Test void installedHooksProduceStrictLiteralOverloads() throws Exception {
        var profile = new MixinPlan.Profile("26.1.2", "neoforge", "26.1.2.71", "runtime", "client");
        var hook = new MixinPlan.Hook("demo:health", "demo.Target", "health", "(IZ)F", "INJECT", "RETURN", "", -1, -1, true, "SERVER", "SERVER_MAIN", 1, true);
        var observe = new MixinPlan.Hook("demo:observe", "demo.Target", "observe", "()I", "INJECT", "RETURN", "", -1, -1, false, "SERVER", "SERVER_MAIN", 1, true);
        var head = new MixinPlan.Hook("demo:head", "demo.Target", "head", "()I", "INJECT", "HEAD", "", -1, -1, true, "SERVER", "SERVER_MAIN", 1, true);
        var cancel = new MixinPlan.Hook("demo:cancel", "demo.Target", "update", "(Ljava/lang/String;)V", "INJECT", "HEAD", "", -1, -1, true, "SERVER", "SERVER_MAIN", 1, false);
        var reference = new MixinPlan.Hook("demo:reference", "demo.Target", "reference", "()[Ljava/lang/String;", "INJECT", "RETURN", "", -1, -1, false, "SERVER", "SERVER_MAIN", 1, false);
        var invoke = new MixinPlan.Hook("demo:invoke", "demo.Target", "compute", "(J)J", "INJECT", "INVOKE", "Ldemo/Helper;scale(J)J", 0, -1, true, "SERVER", "SERVER_MAIN", 1, true);
        var invokeCancel = new MixinPlan.Hook("demo:invoke_cancel", "demo.Target", "notify", "()V", "INJECT", "INVOKE", "Ldemo/Helper;ping()V", -1, -1, true, "SERVER", "SERVER_MAIN", 1, false);
        var modifyArg = new MixinPlan.Hook("demo:modify_arg", "demo.Target", "damage", "(FI)V", "MODIFY_ARG", "HEAD", "", -1, 0, false, "SERVER", "SERVER_MAIN", 1, false);
        var modifyInvokeArg = new MixinPlan.Hook("demo:modify_invoke_arg", "demo.Target", "schedule", "()V", "MODIFY_ARG", "INVOKE", "Ldemo/Helper;delay(JLjava/lang/String;)V", 0, 0, false, "SERVER", "SERVER_MAIN", 1, true);
        var client = new MixinPlan.Hook("demo:client", "demo.Target", "client", "()Z", "INJECT", "RETURN", "", -1, -1, false, "CLIENT", "CLIENT_MAIN", 1, true);
        var plan = new MixinPlan(MixinPlan.ABI, profile, "d".repeat(64), List.of(
                hook, observe, head, cancel, reference, invoke, invokeCancel, modifyArg, modifyInvokeArg, client));
        String text = MixinHookDeclarations.render(List.of(plan), ScriptType.SERVER);
        assertTrue(text.contains("readonly args: readonly [number, boolean]"));
        assertTrue(text.contains("readonly args: readonly [bigint]"));
        assertTrue(text.contains("function modifyArg(id: \"demo:modify_arg\""));
        assertTrue(text.contains("value: bigint;"));
        assertFalse(text.contains("demo:client"));
        assertTrue(MixinHookDeclarations.render(List.of(plan), ScriptType.CLIENT).contains("demo:client"));
        assertTrue(MixinHookDeclarations.render(List.of(), ScriptType.SERVER).isEmpty());
        Path out = Path.of("build/probe-ts-mixin-hooks"); Files.createDirectories(out);
        Files.writeString(out.resolve("hooks.d.ts"), text + "\ndeclare module \"java:demo\" { interface $Target { nativeMarker(): number; } }\n");
        Files.writeString(out.resolve("tsconfig.json"), "{\"compilerOptions\":{\"strict\":true,\"noEmit\":true,\"target\":\"ES2022\",\"types\":[]},\"files\":[\"hooks.d.ts\",\"exercise.ts\"]}");
        Files.writeString(out.resolve("exercise.ts"), """
                MixinEvents.inject("demo:health", event => {
                    const n: number = event.args[0];
                    const flag: boolean = event.args[1];
                    event.returnValue = n + (flag ? 1 : 0);
                    // @ts-expect-error Immutable argument tuple.
                    event.args[0] = 1;
                    // @ts-expect-error Numeric ABI only.
                    event.returnValue = "wrong";
                });
                MixinEvents.inject("demo:head", event => {
                    const initial: number | null = event.returnValue;
                    event.returnValue = 2;
                    // @ts-expect-error Missing HEAD result does not permit a null primitive replacement.
                    event.returnValue = null;
                });
                MixinEvents.inject("demo:observe", event => {
                    // @ts-expect-error Observation cannot replace a return value.
                    event.returnValue = 1;
                });
                MixinEvents.inject("demo:cancel", event => {
                    if (event.self !== null) { const marker: number = event.self.nativeMarker(); }
                    const input: string | null = event.args[0];
                    event.cancel();
                    // @ts-expect-error Void callbacks have no return value control.
                    event.returnValue = 1;
                    // @ts-expect-error Receiver slot is immutable.
                    event.self = null;
                });
                MixinEvents.inject("demo:reference", event => {
                    const result: ReadonlyArray<string | null> | null = event.returnValue;
                    // @ts-expect-error Only cancellable void HEAD/INVOKE hooks support cancel.
                    event.cancel();
                });
                MixinEvents.inject("demo:invoke", event => {
                    const input: bigint = event.args[0];
                    const current: bigint | null = event.returnValue;
                    event.returnValue = input + 1n;
                    // @ts-expect-error Long ABI uses bigint, not number.
                    event.returnValue = 1;
                    // @ts-expect-error Missing INVOKE result does not permit a null primitive replacement.
                    event.returnValue = null;
                });
                MixinEvents.inject("demo:invoke_cancel", event => {
                    event.cancel();
                    // @ts-expect-error Void callbacks have no return value control.
                    event.returnValue = 1;
                });
                MixinEvents.modifyArg("demo:modify_arg", event => {
                    if (event.self !== null) { const marker: number = event.self.nativeMarker(); }
                    const amount: number = event.value;
                    event.value = amount * 2;
                    // @ts-expect-error Numeric ABI only.
                    event.value = "wrong";
                    // @ts-expect-error Receiver slot is immutable.
                    event.self = null;
                });
                MixinEvents.modifyArg("demo:modify_invoke_arg", event => {
                    const ticks: bigint = event.value;
                    event.value = ticks + 20n;
                    // @ts-expect-error Long ABI uses bigint, not number.
                    event.value = 20;
                });
                // @ts-expect-error Unknown modifyArg hook IDs are not a permissive fallback.
                MixinEvents.modifyArg("demo:pending", event => {});
                // @ts-expect-error Client hook IDs do not leak into SERVER completion.
                MixinEvents.inject("demo:client", event => {});
                // @ts-expect-error The declaration module is not an ordinary runtime import.
                import { Mixin } from "nekojs/mixin";
                // @ts-expect-error Unknown hook IDs are not a permissive fallback.
                MixinEvents.inject("demo:pending", event => {});
                // @ts-expect-error A Promise is not a synchronous undefined callback result.
                MixinEvents.inject("demo:health", async event => {});
                """);
    }
}
