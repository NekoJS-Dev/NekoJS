package com.tkisor.nekojs.probe;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.catalog.BindingCatalogEntry;
import com.tkisor.nekojs.api.catalog.NekoScriptCatalogSnapshot;
import com.tkisor.nekojs.api.event.EventListenerToken;
import com.tkisor.nekojs.api.surface.ApiTypeRef;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.probe.backend.python.PythonProbeBackend;
import com.tkisor.nekojs.probe.events.ProbeAssignTypeEventJS;
import com.tkisor.nekojs.probe.events.ProbeEvents;
import com.tkisor.nekojs.probe.events.ProbeModifyTypeEventJS;
import com.tkisor.nekojs.probe.ir.MethodDecl;
import com.tkisor.nekojs.probe.ir.TypeDecl;
import com.tkisor.nekojs.script.ScriptContextRegistry;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import graal.graalvm.polyglot.Context;
import graal.graalvm.polyglot.proxy.ProxyExecutable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

/// Checks probe run isolation, output ownership, failure handling and type override order.
class ProbeCoordinatorHardeningTest {

    /** Static initialization of ScriptType needs Platform (both the Python backend and BindingCatalogEntry touch it). */
    @BeforeAll
    static void initPlatform() {
        TestPlatformInit.ensureInitialized();
    }

    /* ================= fixtures ================= */

    /** Ordering test host: m1 and m2 both return {@link OrderHelper} (SYMBOL slot). */
    public static class OrderHelper {}

    public static class OrderHost {
        public OrderHelper m1() {
            return null;
        }

        public OrderHelper m2() {
            return null;
        }
    }

    /**
     * Scriptable fake backend: render returns the file map given at construction (empty by default)
     * and the default generate method writes and commits it. What contributeEditorConfig does is
     * decided by the action passed to the constructor.
     */
    private static final class FakeBackend implements ProbeBackend {
        private final String languageId;
        private final String name;
        private final boolean needIr;
        private final Function<ProbeContext, Map<String, String>> renderAction;
        private final Runnable editorConfigAction;

        FakeBackend(String languageId, String name, boolean needIr,
                    Function<ProbeContext, Map<String, String>> renderAction, Runnable editorConfigAction) {
            this.languageId = languageId;
            this.name = name;
            this.needIr = needIr;
            this.renderAction = renderAction;
            this.editorConfigAction = editorConfigAction;
        }

        @Override
        public String languageId() {
            return languageId;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public boolean requiresIr() {
            return needIr;
        }

        @Override
        public Map<String, String> render(ProbeContext ctx) {
            return renderAction == null ? Map.of() : renderAction.apply(ctx);
        }

        @Override
        public void contributeEditorConfig(EditorConfigContributor contributor, ProbeContext ctx) {
            if (editorConfigAction != null) {
                editorConfigAction.run();
            }
        }
    }

    /** Fake backend whose render returns a single file {@code markerName → markerContent}. */
    private static FakeBackend markerBackend(String lang, String name, String markerName, String content) {
        return new FakeBackend(lang, name, false, ctx -> Map.of(markerName, content), null);
    }

    /* ================= 1. Concurrency mutex ================= */

    @Test
    void concurrentSecondRunIsRejectedWhileFirstInProgress(@TempDir Path tmp) throws Exception {
        NekoJSPaths paths = NekoJSPaths.fromGameDir(tmp);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean firstSucceeded = new AtomicBoolean(false);
        ProbeBackend blocker = new ProbeBackend() {
            @Override
            public String languageId() {
                return "blocking";
            }

            @Override
            public String name() {
                return "test";
            }

            @Override
            public Map<String, String> render(ProbeContext ctx) {
                entered.countDown();
                try {
                    assertTrue(release.await(60, TimeUnit.SECONDS), "The test must release the backend");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(e);
                }
                return Map.of();
            }
        };

        ProbeCoordinator c = new ProbeCoordinator(paths, ProbeExternalArtifacts.NONE);
        Thread first = new Thread(() -> firstSucceeded.set(c.runProbe(emptySnapshot(), List.of(blocker)).get(0).success()));
        first.start();
        try {
            assertTrue(entered.await(30, TimeUnit.SECONDS), "The first run must enter the backend");
            List<ProbeBackend.GenerateResult> rejected = c.runProbe(emptySnapshot(), List.of(blocker));
            assertEquals(1, rejected.size());
            assertFalse(rejected.get(0).success());
            assertEquals("probe already running", rejected.get(0).message());
        } finally {
            release.countDown();
            first.join(30_000);
        }
        assertFalse(first.isAlive(), "The admitted run must finish after release");
        assertTrue(firstSucceeded.get(), "The first run must succeed");
    }

    /* ================= 2. outputDir de-duplication ================= */

    @Test
    void duplicateOutputDirSkipsLaterBackend(@TempDir Path tmp) throws Exception {
        NekoJSPaths paths = NekoJSPaths.fromGameDir(tmp);
        FakeBackend first = markerBackend("dup", "a", "marker.txt", "from-first");
        AtomicBoolean secondRan = new AtomicBoolean(false);
        FakeBackend second = new FakeBackend("dup", "b", false, ctx -> {
            secondRan.set(true);
            return Map.of("marker.txt", "from-second");
        }, null);

        ProbeCoordinator c = new ProbeCoordinator(paths, ProbeExternalArtifacts.NONE);
        List<ProbeBackend.GenerateResult> results = c.runProbe(emptySnapshot(), List.of(first, second));

        assertEquals(2, results.size(), "结果顺序与输入一致（跳过者也占位）");
        assertTrue(results.get(0).success());
        assertFalse(results.get(1).success());
        assertTrue(results.get(1).message().contains("duplicate output directory"), results.get(1).message());
        assertFalse(secondRan.get(), "同目录的后续 backend 不得执行（staging/swap 会吞掉先跑者产物）");
        assertEquals("from-first", Files.readString(paths.gameDir().resolve(".neko_probe").resolve("dup").resolve("marker.txt")),
                "先跑者产物必须保留");
    }

    /* ================= 3. Backend failure isolation ================= */

    @Test
    void failingBackendDoesNotAffectLaterBackends(@TempDir Path tmp) throws Exception {
        NekoJSPaths paths = NekoJSPaths.fromGameDir(tmp);
        FakeBackend bad = new FakeBackend("bad", "x", false, ctx -> {
            throw new IllegalStateException("boom");
        }, null);
        FakeBackend good = markerBackend("good", "x", "ok.txt", "ok");

        ProbeCoordinator c = new ProbeCoordinator(paths, ProbeExternalArtifacts.NONE);
        List<ProbeBackend.GenerateResult> results = c.runProbe(emptySnapshot(), List.of(bad, good));

        assertFalse(results.get(0).success());
        assertTrue(results.get(0).message().contains("boom"), results.get(0).message());
        assertTrue(results.get(1).success());
        assertEquals("ok", Files.readString(paths.gameDir().resolve(".neko_probe").resolve("good").resolve("ok.txt")));
        assertEquals(paths.gameDir().resolve(".neko_probe").resolve("good"), results.get(1).outputDir(),
                "成功结果应携带输出目录");
    }

    /* ================= 4. editor-config failure does not sink generation (it goes into warnings) ================= */

    @Test
    void editorConfigFailureDoesNotFailGeneration(@TempDir Path tmp) {
        NekoJSPaths paths = NekoJSPaths.fromGameDir(tmp);
        FakeBackend backend = new FakeBackend("ec", "x", false, null, () -> {
            throw new IllegalStateException("editor-config boom");
        });

        ProbeCoordinator c = new ProbeCoordinator(paths, ProbeExternalArtifacts.NONE);
        List<ProbeBackend.GenerateResult> results = c.runProbe(emptySnapshot(), List.of(backend));

        assertEquals(1, results.size());
        assertTrue(results.get(0).success(), "editor-config 失败只降级，生成结果仍为成功");
        assertEquals(1, results.get(0).warnings().size());
        assertTrue(results.get(0).warnings().get(0).contains("editor-config contribution failed"),
                results.get(0).warnings().get(0));
        assertTrue(results.get(0).warnings().get(0).contains("editor-config boom"));
    }

    /* ================= 5/6. Python render failure and leftover recovery ================= */

    @Test
    void pythonRenderFailureKeepsOldOutput(@TempDir Path tmp) throws Exception {
        NekoJSPaths paths = NekoJSPaths.fromGameDir(tmp);
        Path out = paths.gameDir().resolve(".neko_probe").resolve("python");
        Files.createDirectories(out);
        Files.writeString(out.resolve("old-marker.txt"), "keep");

        // A NUL in the class name forces rendering to fail before any output is written.
        TypeDecl good = new TypeDecl(TypeDecl.Kind.CLASS, null, "pkg.a.Foo");
        TypeDecl poison = new TypeDecl(TypeDecl.Kind.CLASS, null, "bad\u0000pkg.Cls");
        ProbeContext ctx = new ProbeContext.Of(emptySnapshot(), List.of(),
                ProbeConfig.defaultConfig(), paths, "python", out, List.of(good, poison), null);

        ProbeBackend.GenerateResult res = new PythonProbeBackend().generate(ctx);

        assertFalse(res.success());
        assertTrue(Files.exists(out.resolve("old-marker.txt")), "渲染失败必须完整保留旧输出");
        assertFalse(Files.exists(out.resolveSibling("python.staging")), "渲染失败不应留下中间目录");
    }

    @Test
    void legacySwapLeftoversAreCleanedUpAndNeverLeakIntoOutput(@TempDir Path tmp) throws Exception {
        NekoJSPaths paths = NekoJSPaths.fromGameDir(tmp);
        Path out = paths.gameDir().resolve(".neko_probe").resolve("python");
        // Legacy .staging and .old directories must be deleted, never restored as output.
        Files.createDirectories(out.resolveSibling("python.staging"));
        Files.writeString(out.resolveSibling("python.staging").resolve("junk.txt"), "half-written");
        Files.createDirectories(out.resolveSibling("python.old"));
        Files.writeString(out.resolveSibling("python.old").resolve("stale.txt"), "old-output");

        TypeDecl good = new TypeDecl(TypeDecl.Kind.CLASS, null, "pkg.a.Foo");
        ProbeContext ctx = new ProbeContext.Of(emptySnapshot(), List.of(),
                ProbeConfig.defaultConfig(), paths, "python", out, List.of(good), null);

        ProbeBackend.GenerateResult res = new PythonProbeBackend().generate(ctx);

        assertTrue(res.success(), res.message());
        assertFalse(Files.exists(out.resolveSibling("python.staging")), "遗留 staging 必须清除");
        assertFalse(Files.exists(out.resolveSibling("python.old")), "遗留 backup 必须清除");
        assertTrue(Files.exists(out.resolve("nekojs").resolve("_java").resolve("pkg").resolve("a").resolve("__init__.pyi")),
                "新产物应正常生成");
        assertFalse(Files.exists(out.resolve("stale.txt")), "遗留 backup 内容不得泄漏进新产物");
        assertEquals(out, res.outputDir());
    }

    /* ================= 7. assign_type before modify_type ================= */

    @Test
    void assignTypeAppliedBeforeModifyTypeExplicitEdit(@TempDir Path tmp) {
        NekoJSPaths paths = NekoJSPaths.fromGameDir(tmp);
        String hostFqn = OrderHost.class.getName();
        String helperFqn = OrderHelper.class.getName();
        AtomicReference<List<TypeDecl>> capturedIr = new AtomicReference<>();
        FakeBackend capture = new FakeBackend("capture", "ir", true, ctx -> {
            capturedIr.set(ctx.ir());
            return Map.of();
        }, null);

        EventListenerToken<ProbeAssignTypeEventJS> assignTok = ProbeEvents.ASSIGN_TYPE.bus()
                .listen((Consumer<ProbeAssignTypeEventJS>) ev -> ev.assign(helperFqn, "number"));
        EventListenerToken<ProbeModifyTypeEventJS> modifyTok = ProbeEvents.MODIFY_TYPE.bus()
                .listen((Consumer<ProbeModifyTypeEventJS>) ev -> {
                    var editor = ev.forClass(hostFqn);
                    if (editor != null) {
                        editor.changeReturnType("m2", "boolean");
                    }
                });
        try {
            ProbeCoordinator c = new ProbeCoordinator(paths, ProbeExternalArtifacts.NONE);
            List<ProbeBackend.GenerateResult> results =
                    c.runProbe(snapshotWithBinding(OrderHost.class), List.of(capture));
            assertTrue(results.get(0).success(), results.get(0).message());
        } finally {
            ProbeEvents.ASSIGN_TYPE.bus().unregister(assignTok);
            ProbeEvents.MODIFY_TYPE.bus().unregister(modifyTok);
        }

        TypeDecl host = capturedIr.get().stream()
                .filter(d -> d.fqn.equals(hostFqn))
                .findFirst()
                .orElseThrow(() -> new AssertionError("OrderHost 不在 IR 中：" + capturedIr.get()));
        MethodDecl m1 = method(host, "m1");
        MethodDecl m2 = method(host, "m2");
        assertEquals(ApiTypeRef.primitive("number"), m1.returnType.ref,
                "未被 modify 触及的槽：assign_type 的重定向应生效");
        assertEquals(ApiTypeRef.primitive("boolean"), m2.returnType.ref,
                "modify_type 的显式设置须在 assign_type 之后应用（不被 assign 二次覆盖）");
        assertTrue(m2.returnType.overridden, "modify 的显式编辑应置 overridden");
        assertTrue(host.mutated);
    }

    private static MethodDecl method(TypeDecl host, String name) {
        return host.methods.stream()
                .filter(m -> m.name.equals(name))
                .findFirst()
                .orElseThrow(() -> new AssertionError("方法 " + name + " 不在 " + host.fqn + " 的 IR 中"));
    }

    @Test
    void asyncProbeUsesLiveGuestCallbacksOnTheOwnerAndRendersOffThread(@TempDir Path tmp) throws Exception {
        var coordinator = new ProbeCoordinator(NekoJSPaths.fromGameDir(tmp), ProbeExternalArtifacts.NONE);
        var owner = Thread.currentThread();
        var pending = new LinkedBlockingQueue<Runnable>();
        var seen = new ArrayList<String>();
        var callbackThreads = new ArrayList<Thread>();
        var renderer = new AtomicReference<Thread>();
        var globals = new AtomicReference<List<String>>();
        var backend = new FakeBackend("capture", "events", true, context -> {
            renderer.set(Thread.currentThread());
            globals.set(context.overrides().globals().stream().map(global -> global.name()).toList());
            return Map.of();
        }, null);
        var request = new ProbeCoordinator.Request(List.of(backend), ProbeConfig.defaultConfig(), Map.of(), null);
        try (var startup = Context.newBuilder("js").allowAllAccess(true).build();
             var server = Context.newBuilder("js").allowAllAccess(true).build()) {
            ScriptContextRegistry.bind(startup, ScriptType.STARTUP);
            ScriptContextRegistry.bind(server, ScriptType.SERVER);
            try {
                for (var context : List.of(startup, server)) {
                    context.getBindings("js").putMember("recordCall", (ProxyExecutable) args -> {
                        callbackThreads.add(Thread.currentThread());
                        seen.add(args[0].asString());
                        return null;
                    });
                }
                ProbeEvents.ASSIGN_TYPE.execute(server.eval("js", "e => recordCall('assign')"));
                ProbeEvents.MODIFY_TYPE.execute(server.eval("js", "e => recordCall('modify')"));
                ProbeEvents.ADD_GLOBAL.execute(startup.eval("js", "e => { recordCall('A'); e.add('A', 'boolean'); }"));
                ProbeEvents.ADD_GLOBAL.execute(server.eval("js", "e => { recordCall('B'); e.add('B', 'boolean'); }"));
                ProbeEvents.SNIPPETS.execute(server.eval("js", "e => recordCall('snippets')"));
                var result = coordinator.runProbeAsync(snapshotWithBinding(OrderHost.class), request, pending::add, () -> true);
                var dispatch = pending.poll(30, TimeUnit.SECONDS);
                assertNotNull(dispatch);
                assertTrue(seen.isEmpty(), "Workers must not enter either guest context");
                ProbeEvents.ADD_GLOBAL.clearTokens(ScriptType.SERVER);
                ProbeEvents.ADD_GLOBAL.execute(server.eval("js", "e => { recordCall('C'); e.add('C', 'boolean'); }"));
                dispatch.run();
                var generated = result.get(30, TimeUnit.SECONDS).getFirst();
                assertTrue(generated.success(), generated.message());
                assertEquals(List.of("assign", "modify", "A", "C", "snippets"), seen);
                assertTrue(callbackThreads.stream().allMatch(thread -> thread == owner));
                assertEquals(List.of("A", "C"), globals.get());
                assertNotSame(owner, renderer.get());
            } finally {
                ProbeEvents.ASSIGN_TYPE.clearTokens(ScriptType.SERVER);
                ProbeEvents.MODIFY_TYPE.clearTokens(ScriptType.SERVER);
                ProbeEvents.SNIPPETS.clearTokens(ScriptType.SERVER);
                ProbeEvents.ADD_GLOBAL.clearTokens(ScriptType.STARTUP);
                ProbeEvents.ADD_GLOBAL.clearTokens(ScriptType.SERVER);
                ScriptContextRegistry.unbind(server);
                ScriptContextRegistry.unbind(startup);
            }
        }
    }

    @Test
    void asyncProbePreservesTheGameClassLoaderForRenderingAndNestedTasks(@TempDir Path tmp) throws Exception {
        var coordinator = new ProbeCoordinator(NekoJSPaths.fromGameDir(tmp), ProbeExternalArtifacts.NONE);
        var pending = new LinkedBlockingQueue<Runnable>();
        var renderer = new AtomicReference<ClassLoader>();
        var worker = new AtomicReference<ClassLoader>();
        var backend = new FakeBackend("typescript", "loader", true, ctx -> {
            renderer.set(Thread.currentThread().getContextClassLoader());
            worker.set(CompletableFuture.supplyAsync(
                    () -> Thread.currentThread().getContextClassLoader(), ctx.sharedPool()).join());
            return Map.of("marker.d.ts", "export {}");
        }, null);
        var request = new ProbeCoordinator.Request(List.of(backend), coordinator.readConfig(), Map.of(), null);
        var caller = Thread.currentThread();
        ClassLoader previous = caller.getContextClassLoader();
        ClassLoader game = new ClassLoader(previous) {};
        CompletableFuture<List<ProbeBackend.GenerateResult>> result;
        try {
            caller.setContextClassLoader(game);
            result = coordinator.runProbeAsync(snapshotWithBinding(OrderHost.class), request, pending::add, () -> true);
        } finally {
            caller.setContextClassLoader(previous);
        }
        Runnable events = pending.poll(30, TimeUnit.SECONDS);
        assertNotNull(events);
        events.run();
        assertTrue(result.get(30, TimeUnit.SECONDS).get(0).success());
        assertSame(game, renderer.get());
        assertSame(game, worker.get());
        assertSame(previous, caller.getContextClassLoader());
    }

    @Test
    void editorResetSharesAdmissionAndOwnerValidationWithGeneration(@TempDir Path tmp) throws Exception {
        var coordinator = new ProbeCoordinator(NekoJSPaths.fromGameDir(tmp), ProbeExternalArtifacts.NONE);
        var owner = Thread.currentThread();
        var resets = new ArrayList<Thread>();
        var resetTarget = new ProbeBackend() {
            @Override public String languageId() { return "fixture"; }
            @Override public String name() { return "reset"; }
            @Override public boolean requiresIr() { return false; }
            @Override public Map<String, String> render(ProbeContext ctx) { return Map.of(); }
            @Override public void resetEditorConfig(NekoJSPaths paths) { resets.add(Thread.currentThread()); }
        };
        var writer = markerBackend("capture", "writer", "marker.txt", "generated");
        var request = new ProbeCoordinator.Request(List.of(writer), ProbeConfig.defaultConfig(), Map.of(), null,
                List.of(resetTarget));
        var pending = new LinkedBlockingQueue<Runnable>();
        var active = new AtomicBoolean(true);
        var first = coordinator.runProbeAsync(emptySnapshot(), request, pending::add, active::get);
        var stopped = pending.poll(30, TimeUnit.SECONDS);
        assertNotNull(stopped);
        assertEquals("probe already running", coordinator.runProbe(emptySnapshot(), request).getFirst().message());
        assertTrue(assertThrows(IllegalStateException.class, coordinator::resetEditorConfigsInternal)
                .getMessage().contains("NEKO-4068"));
        active.set(false);
        assertThrows(ExecutionException.class, () -> first.get(10, TimeUnit.SECONDS));
        stopped.run();
        assertTrue(resets.isEmpty(), "Neither a rejected request nor abandoned work may reset editor files");

        var accepted = coordinator.runProbeAsync(emptySnapshot(), request, pending::add, () -> true);
        var run = pending.poll(30, TimeUnit.SECONDS);
        assertNotNull(run);
        run.run();
        assertTrue(accepted.get(30, TimeUnit.SECONDS).getFirst().success());
        assertEquals(List.of(owner), resets);
    }

    @Test
    void stoppedServerAbandonsQueuedEventsAndReleasesTheProbePermit(@TempDir Path tmp) throws Exception {
        var coordinator = new ProbeCoordinator(NekoJSPaths.fromGameDir(tmp), ProbeExternalArtifacts.NONE);
        var pending = new LinkedBlockingQueue<Runnable>();
        var active = new AtomicBoolean(true);
        var rendered = new AtomicBoolean();
        var backend = new FakeBackend("capture", "shutdown", false, context -> {
            rendered.set(true);
            return Map.of();
        }, null);
        var request = new ProbeCoordinator.Request(List.of(backend), ProbeConfig.defaultConfig(), Map.of(), null);
        var result = coordinator.runProbeAsync(emptySnapshot(), request, pending::add, active::get);
        var dispatch = pending.poll(30, TimeUnit.SECONDS);
        assertNotNull(dispatch);
        active.set(false);
        var failure = assertThrows(ExecutionException.class, () -> result.get(10, TimeUnit.SECONDS));
        assertTrue(failure.getCause().getMessage().contains("[NEKO-4069]"));
        dispatch.run();
        assertFalse(rendered.get());
        var inline = coordinator.runProbeAsync(emptySnapshot(), request, Runnable::run, () -> true);
        var wrongThread = assertThrows(ExecutionException.class, () -> inline.get(10, TimeUnit.SECONDS));
        assertTrue(wrongThread.getCause().getMessage().contains("[NEKO-4069]"));
        assertFalse(rendered.get());
        assertTrue(coordinator.runProbe(emptySnapshot(), request).getFirst().success());
        assertTrue(rendered.get());
    }

    /* ================= Helpers ================= */

    private static NekoScriptCatalogSnapshot emptySnapshot() {
        return new NekoScriptCatalogSnapshot(
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), null, Map.of());
    }

    private static NekoScriptCatalogSnapshot snapshotWithBinding(Class<?> javaType) {
        return new NekoScriptCatalogSnapshot(
                List.of(),
                List.of(BindingCatalogEntry.of("Host", ScriptType.SERVER, javaType, false)),
                List.of(), List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), null, new LinkedHashMap<>());
    }
}
