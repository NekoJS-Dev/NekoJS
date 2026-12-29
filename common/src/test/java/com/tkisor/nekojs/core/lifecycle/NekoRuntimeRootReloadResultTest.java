package com.tkisor.nekojs.core.lifecycle;

import com.tkisor.nekojs.api.JSTypeAdapter;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.catalog.ManualDeclarationCatalogEntry;
import com.tkisor.nekojs.api.catalog.TypeDocCatalogEntry;
import com.tkisor.nekojs.api.data.Binding;
import com.tkisor.nekojs.api.event.EventGroup;
import com.tkisor.nekojs.api.plugin.IPluginRuntime;
import com.tkisor.nekojs.api.recipe.RecipeLifecycleContext;
import com.tkisor.nekojs.api.recipe.RecipeNamespaceEntry;
import com.tkisor.nekojs.api.surface.ApiRuntimeView;
import com.tkisor.nekojs.api.surface.ApiSymbolId;
import com.tkisor.nekojs.api.surface.EnvironmentKey;
import com.tkisor.nekojs.core.NekoCoreContext;
import com.tkisor.nekojs.core.NekoSandboxFactory;
import com.tkisor.nekojs.core.NekoSharedEngine;
import com.tkisor.nekojs.core.ScriptEventBridge;
import com.tkisor.nekojs.core.ScriptLocator;
import com.tkisor.nekojs.core.compiler.ScriptCompilerRegistry;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.error.DefaultErrorTracker;
import com.tkisor.nekojs.core.error.SourceMapRegistry;
import com.tkisor.nekojs.core.fs.ClassFilter;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.module.NekoEsmVirtualModuleRegistry;
import com.tkisor.nekojs.core.module.NekoModulePipeline;
import com.tkisor.nekojs.core.module.NekoModulePipelineCache;
import com.tkisor.nekojs.core.module.NekoTrustContext;
import com.tkisor.nekojs.core.pack.PackScriptView;
import com.tkisor.nekojs.core.plugin.ScriptCompilersPoint;
import com.tkisor.nekojs.core.state.CandidateStatePlan;
import com.tkisor.nekojs.script.FileReloadResult;
import com.tkisor.nekojs.script.ScriptOwner;
import com.tkisor.nekojs.script.ScriptTypeEnv;
import com.tkisor.nekojs.script.prop.ScriptProperty;
import com.tkisor.nekojs.script.prop.ScriptPropertyRegistry;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import graal.graalvm.polyglot.Value;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import com.tkisor.nekojs.api.event.EventGroupRegistry;
import com.tkisor.nekojs.api.event.ModuleEventGroup;
import com.tkisor.nekojs.api.event.StableServerTickEvent;
import com.tkisor.nekojs.core.DefaultScriptEventBridge;
import com.tkisor.nekojs.core.mixin.MixinNativeBridge;
import com.tkisor.nekojs.core.mixin.MixinPlan;
import com.tkisor.nekojs.script.ScriptManager;
import graal.graalvm.polyglot.Context;
import graal.graalvm.polyglot.Engine;
import graal.graalvm.polyglot.proxy.ProxyExecutable;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Assertions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Checks how reload results distinguish a committed candidate, a startup reset and a file reload.
class NekoRuntimeRootReloadResultTest {

    private static class StubPluginRuntime implements IPluginRuntime {
        @Override public Map<String, Binding> bindings(ScriptType type) { return Map.of(); }
        @Override public Map<String, EventGroup> eventGroups() { return Map.of(); }
        @Override public List<JSTypeAdapter<?>> adapters() { return List.of(); }
        @Override public List<TypeDocCatalogEntry> typeDocs() { return List.of(); }
        @Override public List<ManualDeclarationCatalogEntry> manualDeclarations() { return List.of(); }
        @Override public Map<String, String> nodeModules() { return Map.of(); }
        @Override public Map<String, RecipeNamespaceEntry> recipeNamespaces() { return Map.of(); }
        @Override public void beforeRecipeLoading(RecipeLifecycleContext context) {}
        @Override public void afterRecipes(RecipeLifecycleContext context) {}
        @Override public void fireInit() {}
        @Override public void fireInitStartup() {}
        @Override public void fireAfterInit() {}
        @Override public void fireBeforeScriptsLoaded(ScriptType type) {}
        @Override public void fireAfterScriptsLoaded(ScriptType type) {}
        @Override public ApiRuntimeView apiRuntime(EnvironmentKey environment) { return null; }
        @Override public Object managedApiImplementation(ApiSymbolId globalId) { return null; }
    }

    @BeforeAll
    static void initPlatform() {
        Path gameDir = TestPlatformInit.defaultGameDir();
        TestPlatformInit.ensureInitialized(gameDir);
    }

    @BeforeEach
    void clearTestScriptDirectories() throws IOException {
        for (ScriptType type : ScriptType.values()) {
            Path scripts = ScriptTypeEnv.scriptsDir(type);
            Files.createDirectories(scripts);
            try (var files = Files.walk(scripts)) {
                for (Path path : files.filter(path -> !path.equals(scripts))
                        .sorted(Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(path);
                }
            }
        }
    }

    private static ScriptPropertyRegistry newPropertyRegistry() {
        var impl = new ScriptPropertyRegistry.Impl();
        impl.register(ScriptProperty.AFTER);
        impl.register(ScriptProperty.MODLOADED);
        impl.register(ScriptProperty.DISABLE);
        impl.register(ScriptProperty.PRIORITY);
        impl.freeze();
        return impl;
    }

    /**
     * Builds a standalone Engine. NekoSharedEngine compares HostAccess by factory instance
     * identity and a production process has a single assembled factory, so a root with its own
     * factory would hit the shared-engine constraint; this test does not rely on that
     * process-wide exception.
     */
    private static NekoRuntimeRoot newRoot(ScriptEventBridge bridge) {
        return newRoot(bridge, SandboxConfig.defaultConfig());
    }

    private static NekoRuntimeRoot newRoot(ScriptEventBridge bridge, SandboxConfig config) {
        return newRoot(bridge, config, new StubPluginRuntime());
    }

    private static NekoRuntimeRoot newRoot(ScriptEventBridge bridge, SandboxConfig config, IPluginRuntime runtime) {
        NekoJSPaths paths = NekoJSPaths.get();
        DefaultErrorTracker tracker = new DefaultErrorTracker(paths, config);
        NekoCoreContext core = new NekoCoreContext(
                Engine.newBuilder().build(), config, ClassFilter.INSTANCE, tracker);
        ScriptCompilerRegistry compilers = ScriptCompilersPoint.createBundledRegistry();
        NekoModulePipelineCache cache = new NekoModulePipelineCache(
                new NekoModulePipeline(compilers, config),
                new SourceMapRegistry(paths.root()), new NekoEsmVirtualModuleRegistry(paths.root()),
                NekoTrustContext.local());
        NekoSandboxFactory sandboxFactory = new NekoSandboxFactory(
                core, paths, runtime, cache);
        return new NekoRuntimeRoot(core, runtime, bridge,
                newPropertyRegistry(), sandboxFactory, cache);
    }

    @Test
    void mixinHooksUseCandidateRollbackDuplicatePreflightAndRootLeases() throws Exception {
        Path dir = ScriptTypeEnv.scriptsDir(ScriptType.SERVER);
        Files.createDirectories(dir);
        try (var files = Files.list(dir)) { for (Path file : files.toList()) Files.deleteIfExists(file); }
        String hash = "a".repeat(64);
        var profile = new MixinPlan.Profile("26.1.2", "neoforge", "26.1.2.71", "runtime", "client");
        var hook = new MixinPlan.Hook("demo:health", "demo.Target", "health", "()F", "INJECT", "RETURN", "", "", "", -1, -1, "", "", false, false, true, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        var plan = new MixinPlan(MixinPlan.ABI, profile, hash, List.of(hook));
        var root = newRoot(ScriptEventBridge.EMPTY);
        var mainThread = Thread.currentThread();
        root.mixins().install(List.of(plan), profile, thread -> Thread.currentThread() == mainThread);
        try {
            writeScript(ScriptType.SERVER, "mixin-hook.js", "MixinEvents.inject('demo:health', e => { e.returnValue = 40; });");
            root.createScriptManager(ScriptType.SERVER).discoverScripts(); root.scriptManagerOf(ScriptType.SERVER).loadScripts();
            assertTrue(root.errorTracker().getAllErrors().isEmpty(), () -> root.errorTracker().getAllErrors().stream().map(error -> error.getFullDetailText()).toList().toString());
            assertTrue(MixinNativeBridge.enabled(hash, hook.id()), () -> "candidate=" + ScriptManager.isAnyCandidatePreparing());
            assertEquals(40F, MixinNativeBridge.invoke(hash, hook.id(), null, new Object[0], 20F).value(), () -> root.errorTracker().getAllErrors().stream().map(error -> error.getFullDetailText()).toList().toString());
            writeScript(ScriptType.SERVER, "mixin-hook.js", "MixinEvents.inject('demo:health', e => { e.returnValue = 41; });");
            assertTrue(root.reload(ScriptType.SERVER).success());
            assertEquals(41F, MixinNativeBridge.invoke(hash, hook.id(), null, new Object[0], 20F).value());
            writeScript(ScriptType.SERVER, "mixin-hook.js", "MixinEvents.inject('demo:health', e => { e.returnValue = 99; }); throw new Error('rollback fixture');");
            assertThrows(NekoReloadException.class, () -> root.reload(ScriptType.SERVER));
            assertEquals(41F, MixinNativeBridge.invoke(hash, hook.id(), null, new Object[0], 20F).value());
            writeScript(ScriptType.SERVER, "mixin-hook.js", "MixinEvents.inject('demo:health', e => {}); MixinEvents.inject('demo:health', e => {});");
            assertThrows(NekoReloadException.class, () -> root.reload(ScriptType.SERVER));
            assertEquals(41F, MixinNativeBridge.invoke(hash, hook.id(), null, new Object[0], 20F).value());
            writeScript(ScriptType.SERVER, "mixin-hook.js", "MixinEvents.inject('demo:health', e => { e.returnValue = 99; return Promise.resolve(); });");
            assertTrue(root.reload(ScriptType.SERVER).success());
            assertFalse(MixinNativeBridge.invoke(hash, hook.id(), null, new Object[0], 20F).changed());
            var wrongThread = CompletableFuture.supplyAsync(() -> MixinNativeBridge.enabled(hash, hook.id()));
            assertFalse(wrongThread.get());
            root.mixins().clearCallbacks();
            assertFalse(MixinNativeBridge.enabled(hash, hook.id()));
            writeScript(ScriptType.SERVER, "mixin-hook.js", "MixinEvents.inject('demo:health', e => { e.returnValue = 42; });");
            assertTrue(root.reload(ScriptType.SERVER).success());
            assertEquals(42F, MixinNativeBridge.invoke(hash, hook.id(), null, new Object[0], 20F).value());
        } finally { root.closeSilently(); }
        assertFalse(MixinNativeBridge.enabled(hash, hook.id()));
    }

    @Test
    void mixinModifyArgHooksSupportReloadRollbackAndKindEnforcement() throws Exception {
        Path dir = ScriptTypeEnv.scriptsDir(ScriptType.SERVER);
        Files.createDirectories(dir);
        try (var files = Files.list(dir)) { for (Path file : files.toList()) Files.deleteIfExists(file); }
        String hash = "b".repeat(64);
        var profile = new MixinPlan.Profile("26.1.2", "neoforge", "26.1.2.71", "runtime", "client");
        var injectHook = new MixinPlan.Hook("demo:health", "demo.Target", "health", "()F", "INJECT", "RETURN", "", "", "", -1, -1, "", "", false, false, true, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        var modifyHook = new MixinPlan.Hook("demo:damage", "demo.Target", "hurt", "(F)V", "MODIFY_ARG", "INVOKE", "Ldemo/Target;apply(F)V", "", "", -1, 0, "", "", false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        var plan = new MixinPlan(MixinPlan.ABI, profile, hash, List.of(injectHook, modifyHook));
        var root = newRoot(ScriptEventBridge.EMPTY);
        var mainThread = Thread.currentThread();
        root.mixins().install(List.of(plan), profile, thread -> Thread.currentThread() == mainThread);
        try {
            writeScript(ScriptType.SERVER, "mixin-modify-arg.js", "MixinEvents.modifyArg('demo:damage', e => { e.value = e.value * 2; });");
            root.createScriptManager(ScriptType.SERVER).discoverScripts();
            root.scriptManagerOf(ScriptType.SERVER).loadScripts();
            assertTrue(root.errorTracker().getAllErrors().isEmpty(), () -> root.errorTracker().getAllErrors().stream().map(error -> error.getFullDetailText()).toList().toString());
            assertTrue(MixinNativeBridge.enabled(hash, modifyHook.id()));
            assertEquals(new MixinNativeBridge.Decision(true, 10F), MixinNativeBridge.invoke(hash, modifyHook.id(), null, new Object[0], 5F));

            writeScript(ScriptType.SERVER, "mixin-modify-arg.js", "MixinEvents.modifyArg('demo:damage', e => { e.value = e.value + 3; });");
            assertTrue(root.reload(ScriptType.SERVER).success());
            assertEquals(new MixinNativeBridge.Decision(true, 8F), MixinNativeBridge.invoke(hash, modifyHook.id(), null, new Object[0], 5F));

            writeScript(ScriptType.SERVER, "mixin-modify-arg.js", "MixinEvents.modifyArg('demo:damage', e => { e.value = 999; }); throw new Error('rollback fixture');");
            assertThrows(NekoReloadException.class, () -> root.reload(ScriptType.SERVER));
            assertEquals(new MixinNativeBridge.Decision(true, 8F), MixinNativeBridge.invoke(hash, modifyHook.id(), null, new Object[0], 5F));

            writeScript(ScriptType.SERVER, "mixin-modify-arg.js", "MixinEvents.inject('demo:damage', e => {});");
            assertThrows(NekoReloadException.class, () -> root.reload(ScriptType.SERVER));
            assertEquals(new MixinNativeBridge.Decision(true, 8F), MixinNativeBridge.invoke(hash, modifyHook.id(), null, new Object[0], 5F));

            writeScript(ScriptType.SERVER, "mixin-modify-arg.js", "MixinEvents.modifyArg('demo:health', e => {});");
            assertThrows(NekoReloadException.class, () -> root.reload(ScriptType.SERVER));
            assertEquals(new MixinNativeBridge.Decision(true, 8F), MixinNativeBridge.invoke(hash, modifyHook.id(), null, new Object[0], 5F));

            writeScript(ScriptType.SERVER, "mixin-modify-arg.js", "MixinEvents.modifyArg('demo:damage', e => { e.value = 99; return Promise.resolve(); });");
            assertTrue(root.reload(ScriptType.SERVER).success());
            assertFalse(MixinNativeBridge.invoke(hash, modifyHook.id(), null, new Object[0], 5F).changed());
        } finally { root.closeSilently(); }
        assertFalse(MixinNativeBridge.enabled(hash, modifyHook.id()));
    }

    @Test
    void mixinModifyConstantHooksSupportReloadRollbackAndKindEnforcement() throws Exception {
        Path dir = ScriptTypeEnv.scriptsDir(ScriptType.SERVER);
        Files.createDirectories(dir);
        try (var files = Files.list(dir)) { for (Path file : files.toList()) Files.deleteIfExists(file); }
        String hash = "c".repeat(64);
        var profile = new MixinPlan.Profile("26.1.2", "neoforge", "26.1.2.71", "runtime", "client");
        var injectHook = new MixinPlan.Hook("demo:health", "demo.Target", "health", "()F", "INJECT", "RETURN", "", "", "", -1, -1, "", "", false, false, true, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        var constHook = new MixinPlan.Hook("demo:cap", "demo.Target", "cap", "()I", "MODIFY_CONSTANT", "CONSTANT", "", "", "", -1, -1, "I", "10", false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        var plan = new MixinPlan(MixinPlan.ABI, profile, hash, List.of(injectHook, constHook));
        var root = newRoot(ScriptEventBridge.EMPTY);
        var mainThread = Thread.currentThread();
        root.mixins().install(List.of(plan), profile, thread -> Thread.currentThread() == mainThread);
        try {
            writeScript(ScriptType.SERVER, "mixin-modify-constant.js", "MixinEvents.modifyConstant('demo:cap', e => { e.value = e.value + 5; });");
            root.createScriptManager(ScriptType.SERVER).discoverScripts();
            root.scriptManagerOf(ScriptType.SERVER).loadScripts();
            assertTrue(root.errorTracker().getAllErrors().isEmpty(), () -> root.errorTracker().getAllErrors().stream().map(error -> error.getFullDetailText()).toList().toString());
            assertTrue(MixinNativeBridge.enabled(hash, constHook.id()));
            assertEquals(new MixinNativeBridge.Decision(true, 15), MixinNativeBridge.invoke(hash, constHook.id(), null, new Object[0], 10));

            writeScript(ScriptType.SERVER, "mixin-modify-constant.js", "MixinEvents.modifyConstant('demo:cap', e => { e.value = e.value * 3; });");
            assertTrue(root.reload(ScriptType.SERVER).success());
            assertEquals(new MixinNativeBridge.Decision(true, 30), MixinNativeBridge.invoke(hash, constHook.id(), null, new Object[0], 10));

            writeScript(ScriptType.SERVER, "mixin-modify-constant.js", "MixinEvents.modifyConstant('demo:cap', e => { e.value = 999; }); throw new Error('rollback fixture');");
            assertThrows(NekoReloadException.class, () -> root.reload(ScriptType.SERVER));
            assertEquals(new MixinNativeBridge.Decision(true, 30), MixinNativeBridge.invoke(hash, constHook.id(), null, new Object[0], 10));

            writeScript(ScriptType.SERVER, "mixin-modify-constant.js", "MixinEvents.inject('demo:cap', e => {});");
            assertThrows(NekoReloadException.class, () -> root.reload(ScriptType.SERVER));
            assertEquals(new MixinNativeBridge.Decision(true, 30), MixinNativeBridge.invoke(hash, constHook.id(), null, new Object[0], 10));

            writeScript(ScriptType.SERVER, "mixin-modify-constant.js", "MixinEvents.modifyConstant('demo:health', e => {});");
            assertThrows(NekoReloadException.class, () -> root.reload(ScriptType.SERVER));
            assertEquals(new MixinNativeBridge.Decision(true, 30), MixinNativeBridge.invoke(hash, constHook.id(), null, new Object[0], 10));
        } finally { root.closeSilently(); }
        assertFalse(MixinNativeBridge.enabled(hash, constHook.id()));
    }

    @Test
    void mixinRedirectHooksSupportReloadRollbackAndKindEnforcement() throws Exception {
        Path dir = ScriptTypeEnv.scriptsDir(ScriptType.SERVER);
        Files.createDirectories(dir);
        try (var files = Files.list(dir)) { for (Path file : files.toList()) Files.deleteIfExists(file); }
        String hash = "d".repeat(64);
        var profile = new MixinPlan.Profile("26.1.2", "neoforge", "26.1.2.71", "runtime", "client");
        var injectHook = new MixinPlan.Hook("demo:health", "demo.Target", "health", "()F", "INJECT", "RETURN", "", "", "", -1, -1, "", "", false, false, true, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        var calcHook = new MixinPlan.Hook("demo:calc", "demo.Target", "run", "()V", "REDIRECT", "INVOKE", "Ldemo/Helper;compute(I)I", "", "", -1, -1, "", "", false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        var notifyHook = new MixinPlan.Hook("demo:notify", "demo.Target", "run", "()V", "REDIRECT", "INVOKE", "Ldemo/Helper;ping()V", "", "", -1, -1, "", "", true, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        var plan = new MixinPlan(MixinPlan.ABI, profile, hash, List.of(injectHook, calcHook, notifyHook));
        var root = newRoot(ScriptEventBridge.EMPTY);
        var mainThread = Thread.currentThread();
        root.mixins().install(List.of(plan), profile, thread -> Thread.currentThread() == mainThread);
        try {
            writeScript(ScriptType.SERVER, "mixin-redirect.js",
                    "MixinEvents.redirect('demo:calc', e => { e.returnValue = e.args[0] + 10; });\n"
                            + "MixinEvents.redirect('demo:notify', e => { e.cancel(); });\n");
            root.createScriptManager(ScriptType.SERVER).discoverScripts();
            root.scriptManagerOf(ScriptType.SERVER).loadScripts();
            assertTrue(root.errorTracker().getAllErrors().isEmpty(), () -> root.errorTracker().getAllErrors().stream().map(error -> error.getFullDetailText()).toList().toString());
            assertTrue(MixinNativeBridge.enabled(hash, calcHook.id()));
            assertEquals(new MixinNativeBridge.Decision(true, 17), MixinNativeBridge.invoke(hash, calcHook.id(), null, new Object[]{7}, new Object()));
            assertEquals(new MixinNativeBridge.Decision(true, null), MixinNativeBridge.invoke(hash, notifyHook.id(), null, new Object[0], null));

            writeScript(ScriptType.SERVER, "mixin-redirect.js",
                    "MixinEvents.redirect('demo:calc', e => { e.returnValue = e.args[0] * 4; });\n");
            assertTrue(root.reload(ScriptType.SERVER).success());
            assertEquals(new MixinNativeBridge.Decision(true, 28), MixinNativeBridge.invoke(hash, calcHook.id(), null, new Object[]{7}, new Object()));
            assertFalse(MixinNativeBridge.enabled(hash, notifyHook.id()));

            writeScript(ScriptType.SERVER, "mixin-redirect.js",
                    "MixinEvents.redirect('demo:calc', e => { e.returnValue = 999; }); throw new Error('rollback fixture');");
            assertThrows(NekoReloadException.class, () -> root.reload(ScriptType.SERVER));
            assertEquals(new MixinNativeBridge.Decision(true, 28), MixinNativeBridge.invoke(hash, calcHook.id(), null, new Object[]{7}, new Object()));

            writeScript(ScriptType.SERVER, "mixin-redirect.js", "MixinEvents.inject('demo:calc', e => {});");
            assertThrows(NekoReloadException.class, () -> root.reload(ScriptType.SERVER));
            assertEquals(new MixinNativeBridge.Decision(true, 28), MixinNativeBridge.invoke(hash, calcHook.id(), null, new Object[]{7}, new Object()));

            writeScript(ScriptType.SERVER, "mixin-redirect.js", "MixinEvents.redirect('demo:health', e => {});");
            assertThrows(NekoReloadException.class, () -> root.reload(ScriptType.SERVER));
            assertEquals(new MixinNativeBridge.Decision(true, 28), MixinNativeBridge.invoke(hash, calcHook.id(), null, new Object[]{7}, new Object()));
        } finally { root.closeSilently(); }
        assertFalse(MixinNativeBridge.enabled(hash, calcHook.id()));
    }

    private static void writeScript(ScriptType type, String fileName, String source) throws Exception {
        Path dir = ScriptTypeEnv.scriptsDir(type);
        Files.createDirectories(dir);
        Files.writeString(dir.resolve(fileName), source);
        dir.resolve(fileName).toFile().deleteOnExit();
    }

    public record SourceTick(int tick) {}

    @Test
    void stableTickSnapshotsUseSourceValuesAcrossSuccessfulAndFailedReloadWithoutDuplicateListeners() throws Exception {
        var registry = new EventGroupRegistry.Impl().scopedTo("nekojs");
        var group = EventGroup.of("ServerEvents");
        var pre = group.server("tickPre", SourceTick.class, api -> api.stable().view(
                StableServerTickEvent.class,
                event -> new StableServerTickEvent(event.tick())).scriptTypes(ScriptType.SERVER));
        var post = group.server("tickPost", SourceTick.class, api -> api.stable().view(
                StableServerTickEvent.class,
                event -> new StableServerTickEvent(event.tick())).scriptTypes(ScriptType.SERVER));
        registry.register(group);
        var seen = new ArrayList<String>();
        var recorder = (ProxyExecutable) arguments -> {
            seen.add(arguments[0].asString() + ":" + arguments[1].asLong());
            return null;
        };
        var runtime = new StubPluginRuntime() {
            @Override public Map<String, Binding> bindings(ScriptType type) { return Map.of("recordTick", Binding.of("recordTick", recorder)); }
            @Override public Map<String, EventGroup> eventGroups() { return registry.view(); }
            @Override public List<ModuleEventGroup> moduleEventGroups() { return registry.moduleGroups(); }
            @Override public List<EventGroup> lifecycleEventGroups() { return registry.sources(); }
        };
        var bridge = new DefaultScriptEventBridge(null);
        bridge.setPluginRuntime(runtime);
        Path dir = ScriptTypeEnv.scriptsDir(ScriptType.SERVER);
        Files.createDirectories(dir);
        try (var stream = Files.list(dir)) {
            for (Path path : stream.toList()) Files.deleteIfExists(path);
        }
        String source = "const { ServerEvents: ticks } = require('nekojs:event/stable');\n"
                + "ticks.tickPre(e => recordTick('v1-pre', e.tick));\n"
                + "ticks.tickPost(e => recordTick('v1-post', e.tick));\n";
        writeScript(ScriptType.SERVER, "stable-ticks.js", source);
        var root = newRoot(bridge, SandboxConfig.defaultConfig(), runtime);
        try {
            root.createScriptManager(ScriptType.SERVER).discoverScripts();
            root.scriptManagerOf(ScriptType.SERVER).loadScripts();
            pre.post(new SourceTick(37));
            post.post(new SourceTick(37));
            assertEquals(List.of("v1-pre:37", "v1-post:37"), seen);
            writeScript(ScriptType.SERVER, "stable-ticks.js", source.replace("v1-", "v2-"));
            assertTrue(root.reload(ScriptType.SERVER).success());
            pre.post(new SourceTick(91));
            post.post(new SourceTick(91));
            assertEquals(List.of("v1-pre:37", "v1-post:37", "v2-pre:91", "v2-post:91"), seen);
            writeScript(ScriptType.SERVER, "stable-ticks.js", source.replace("v1-", "candidate-") + "throw new Error('fixture rollback');");
            Assertions.assertThrows(NekoReloadException.class, () -> root.reload(ScriptType.SERVER));
            pre.post(new SourceTick(105));
            post.post(new SourceTick(105));
            assertEquals(List.of("v1-pre:37", "v1-post:37", "v2-pre:91", "v2-post:91", "v2-pre:105", "v2-post:105"), seen);
        } finally {
            root.closeSilently();
            Files.deleteIfExists(dir.resolve("stable-ticks.js"));
        }
        assertFalse(pre.hasListeners());
        assertFalse(post.hasListeners());
    }

    @Test
    void startupReloadKeepsExplicitNonTransactionalBoundary() throws Exception {
        writeScript(ScriptType.STARTUP, "marker.js", "console.info('startup marker');\n");
        NekoRuntimeRoot root = newRoot(ScriptEventBridge.EMPTY);
        try {
            root.createScriptManager(ScriptType.STARTUP).discoverScripts();
            root.scriptManagerOf(ScriptType.STARTUP).loadScripts();

            NekoRuntimeRoot.ReloadResult result = root.reload(ScriptType.STARTUP);
            assertTrue(result.success(), "STARTUP reload keeps working (reset+load semantics)");
            assertEquals(ReloadPhase.STARTUP, result.phase(),
                    "STARTUP reload must be explicitly marked as the non-transactional boundary (AC6)");
            assertTrue(result.generation() >= 0, "result carries the generation");
            // Irreversible platform registrations require a loader restart even after a successful reset.
            assertTrue(result.nonTransactional(), "STARTUP result must be identifiable as non-transactional");
            assertTrue(result.requiresLoaderRestart(), "STARTUP result must ask the caller for a loader restart");

            NekoRuntimeRoot.ReloadResult fileResult = root.reloadFile(ScriptType.STARTUP, Path.of("marker.js"));
            assertTrue(fileResult.success());
            assertEquals(ReloadPhase.STARTUP, fileResult.phase(),
                    "targeted STARTUP reload must retain the full reset+load phase");
            assertTrue(fileResult.requiresLoaderRestart());
        } finally {
            root.closeSilently();
        }
    }

    @Test
    void testRunReportsUnconfiguredWithoutCreatingAManager() {
        NekoRuntimeRoot root = newRoot(ScriptEventBridge.EMPTY);
        try {
            var result = root.runTests();
            assertFalse(result.isConfigured());
            assertFalse(result.isCompleted());
            assertNull(root.scriptManagerOrNull(ScriptType.TEST),
                    "an unconfigured TEST command must not create a partial manager");
        } finally {
            root.closeSilently();
        }
    }

    @Test
    void reloadResultPhasesExposeCommitAndFileBoundaries() throws Exception {
        writeScript(ScriptType.SERVER, "marker.js", "console.info('server marker');\n");
        NekoRuntimeRoot root = newRoot(ScriptEventBridge.EMPTY);
        try {
            root.createScriptManager(ScriptType.SERVER).discoverScripts();
            root.scriptManagerOf(ScriptType.SERVER).loadScripts();

            NekoRuntimeRoot.ReloadResult result = root.reload(ScriptType.SERVER);
            assertTrue(result.success());
            assertEquals(ReloadPhase.COMMIT, result.phase(),
                    "transactional reload success must surface the commit boundary");
            assertTrue(!result.nonTransactional(), "transactional reload must not be marked non-transactional");
            assertTrue(!result.requiresLoaderRestart(), "transactional reload must not ask for a loader restart");

            NekoRuntimeRoot.ReloadResult fileSuccess = root.reloadFile(ScriptType.SERVER, Path.of("marker.js"));
            assertTrue(fileSuccess.success());
            assertEquals(ReloadPhase.FILE, fileSuccess.phase(),
                    "single-file reload success must keep the FILE phase");
            assertTrue(fileSuccess.sourceLocation().endsWith("marker.js"));

            NekoRuntimeRoot.ReloadResult fileResult = root.reloadFile(ScriptType.SERVER,
                    ScriptTypeEnv.scriptsDir(ScriptType.SERVER).resolve("missing-file.js"));
            assertEquals(false, fileResult.success());
            assertEquals(ReloadPhase.FILE, fileResult.phase(),
                    "single-file reload failure must surface the FILE phase");
            assertTrue(fileResult.error() != null, "failure result carries the error");
            // A failed file reload must retain the source location.
            assertTrue(fileResult.sourceLocation() != null
                            && fileResult.sourceLocation().endsWith("missing-file.js"),
                    "FILE failure result must carry the source location: " + fileResult.sourceLocation());
            assertTrue(fileResult.nonTransactional(), "FILE reload is a non-candidate path (AC6 surface)");
            assertTrue(!fileResult.requiresLoaderRestart(), "FILE reload does not require a loader restart");
        } finally {
            root.closeSilently();
        }
    }

    @Test
    void fileErrorReportsItsOriginalCauseAndDoesNotPoisonOtherReloads() throws Exception {
        var type = ScriptType.SERVER;
        Path file = Path.of("marker.js");
        writeScript(type, "marker.js", "console.info('healthy');");
        writeScript(type, "other.js", "console.info('unrelated');");
        try (var root = newRoot(ScriptEventBridge.EMPTY)) {
            var manager = root.createScriptManager(type);
            manager.discoverScripts();
            manager.loadScripts();
            assertEquals(0, root.errors().count());
            long generation = manager.generationId();
            var removed = new ArrayList<String>();
            assertFalse(root.reloadFile(type, Path.of("missing.js"), removed::add).success());
            assertTrue(removed.isEmpty(), "Rejected files must not revoke existing commands");

            writeScript(type, "marker.js", "throw new Error('ordinary-file-error');");
            var failed = root.reloadFile(type, file, removed::add);
            assertFalse(failed.success());
            assertEquals(ReloadPhase.FILE, failed.phase());
            assertEquals(file.toString(), failed.sourceLocation());
            assertEquals(FileReloadResult.Outcome.FAILURE, failed.fileResult().outcome());
            Assertions.assertSame(failed.fileResult().error(), failed.error());
            assertTrue(failed.error().getMessage().contains("ordinary-file-error"));
            assertEquals(List.of("nekojs:server/marker.js"), removed);
            assertEquals(1, root.errors().count());
            assertFalse(root.isActiveFailed(type));
            assertEquals(generation, failed.generation());
            String text = RuntimeCommandResultFormatter.reloadResult(failed, false);
            assertTrue(text.contains("reload failed") && text.contains("ordinary-file-error"), text);
            assertFalse(text.contains("completed"), text);

            var unrelated = root.reloadFile(type, Path.of("other.js"));
            assertTrue(unrelated.success(), "A previous error in another script must not fail this reload");
            assertEquals(1, root.errors().count());
            writeScript(type, "marker.js", "console.info('recovered');");
            var repaired = root.reloadFile(type, file);
            assertTrue(repaired.success());
            assertEquals(FileReloadResult.Outcome.SUCCESS, repaired.fileResult().outcome());
            assertEquals(0, root.errors().count());
            assertEquals(generation, repaired.generation());
            assertEquals(FileReloadResult.Outcome.FAILURE, failed.fileResult().outcome());
        }
    }

    @Test
    void sharedModuleReloadReportsPartialFailureAndCleansOnlyAffectedEntries() throws Exception {
        var type = ScriptType.SERVER;
        Path file = Path.of("shared.mjs");
        writeScript(type, "shared.mjs", "export const broken = false;");
        writeScript(type, "a-fails.mjs", """
                import { broken } from './shared.mjs';
                if (broken) throw new Error('dependent-failed');
                """);
        writeScript(type, "b-works.mjs", "import { broken } from './shared.mjs'; console.info(String(broken));");
        writeScript(type, "unrelated.js", "console.info('unrelated');");
        try (var root = newRoot(ScriptEventBridge.EMPTY)) {
            var manager = root.createScriptManager(type);
            manager.discoverScripts();
            manager.loadScripts();
            assertEquals(0, root.errors().count());
            var removed = new ArrayList<String>();
            writeScript(type, "shared.mjs", "export const broken = true;");
            var partial = root.reloadFile(type, file, removed::add);
            assertFalse(partial.success());
            assertEquals(ReloadPhase.FILE, partial.phase());
            assertEquals(file.toString(), partial.sourceLocation());
            assertEquals(FileReloadResult.Outcome.PARTIAL, partial.fileResult().outcome());
            assertTrue(partial.error().getMessage().contains("dependent-failed"));
            assertEquals(List.of("nekojs:server/a-fails.mjs", "nekojs:server/b-works.mjs", "nekojs:server/shared.mjs"), removed);
            var entries = partial.fileResult().entries();
            assertEquals(removed, entries.stream().map(PackScriptView::scriptId).toList());
            assertEquals(List.of(PackScriptView.Status.FAILED, PackScriptView.Status.EXECUTED, PackScriptView.Status.EXECUTED),
                    entries.stream().map(PackScriptView::status).toList());
            String message = RuntimeCommandResultFormatter.reloadResult(partial, false);
            assertTrue(message.contains("partial reload") && message.contains("a-fails.mjs"), message);
            assertFalse(root.isActiveFailed(type));
            assertEquals(1, root.errors().count());

            writeScript(type, "shared.mjs", "export const broken = false;");
            var repaired = root.reloadFile(type, file);
            assertTrue(repaired.success());
            assertEquals(0, root.errors().count());
            assertEquals(partial.generation(), repaired.generation());
        }
    }

    private static NekoRuntimeRoot recordingRoot(List<String> calls) {
        ProxyExecutable record = args -> {
            calls.add(args[0].asString());
            return null;
        };
        return newRoot(ScriptEventBridge.EMPTY, SandboxConfig.defaultConfig(), new StubPluginRuntime() {
            @Override public Map<String, Binding> bindings(ScriptType type) {
                return Map.of("recordCall", Binding.of("recordCall", record));
            }
        });
    }

    @Test
    void aMissingPackSelectorKeepsTheOriginalFlatListenerRoute() throws Exception {
        var type = ScriptType.SERVER;
        writeScript(type, "entry.js", "globalThis.value = 1;");
        // This bridge supports flat listener replacement only.
        var bridge = new ScriptEventBridge() {
            @Override public void bindEvents(Value bindings, ScriptType scriptType) {}
            @Override public void clearListeners(ScriptType scriptType) {}
        };
        try (var root = newRoot(bridge)) {
            var manager = root.createScriptManager(type);
            root.reload(type);
            long generation = manager.generationId();
            assertFalse(root.reloadPack(type, "missing").success());
            assertEquals(generation, manager.generationId());
            writeScript(type, "entry.js", "globalThis.value = 2;");
            var result = root.reload(type);
            assertTrue(result.success());
            assertEquals(generation + 1, result.generation());
            assertEquals(2, manager.activeContextForPackOwner().eval("js", "globalThis.value").asInt());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void retirementWarningsKeepTheNewGenerationAndItsPostCommitWork(boolean managed) throws Exception {
        var type = ScriptType.SERVER;
        writeScript(type, "entry.js", "globalThis.value = 1;");
        var finished = new ArrayList<String>();
        try (var root = newRoot(ScriptEventBridge.EMPTY)) {
            var manager = root.createScriptManager(type);
            if (managed) {
                assertTrue(root.reloadPack(type, null).success());
            } else {
                assertTrue(root.reload(type).success());
            }
            long generation = manager.generationId();
            var old = new ScriptOwner(type, manager.activeContextForPackOwner(), "nekojs:server/entry.js");
            root.registerDomainCollector(new CandidateDomainCollector() {
                @Override public String domain() { return "retirement"; }
                @Override public ScriptType scriptType() { return type; }
                @Override public void collect(Handle handle) {
                    handle.registerPlan(new CandidateStatePlan() {
                        @Override public String domain() { return "retirement"; }
                        @Override public void preflight() {}
                        @Override public void publish() {}
                        @Override public void afterCommit() { finished.add("committed"); }
                        @Override public void discard() {}
                    });
                }
            });
            old.scope().onClose(manager::reloadScripts);
            writeScript(type, "entry.js", "globalThis.value = 2;");
            var result = root.reload(type);
            assertTrue(result.success());
            assertEquals(generation + 1, result.generation());
            assertFalse(old.isActive());
            assertEquals(2, manager.activeContextForPackOwner().eval("js", "globalThis.value").asInt());
            assertEquals(1, result.cleanupFailures().size());
            assertTrue(result.cleanupFailures().getFirst().contains("REJECTED_REENTRANT"));
            assertEquals(List.of("committed"), finished);
            String message = RuntimeCommandResultFormatter.reloadResult(result, false);
            assertTrue(message.contains("reload committed") && message.contains("cleanup failures: 1"), message);
            if (!managed) assertEquals("server scripts ready", ReloadProgressTracker.snapshot().message());

            var active = new ScriptOwner(type, manager.activeContextForPackOwner(), "nekojs:server/entry.js");
            active.scope().onClose(() -> { throw new IllegalStateException("retirement fixture"); });
            var second = root.reload(type);
            assertTrue(second.success());
            assertEquals(generation + 2, second.generation());
            assertTrue(second.cleanupFailures().getFirst().contains("retirement fixture"));
            assertTrue(root.reload(type).cleanupFailures().isEmpty(), "Warnings belong to one reload only");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"mjs", "cjs"})
    void reloadingOneImporterKeepsSiblingEdgesAndTheSharedEntry(String extension) throws Exception {
        var type = ScriptType.SERVER;
        boolean esm = extension.equals("mjs");
        String shared = "shared." + extension;
        String entryA = "a." + extension;
        String entryC = "c." + extension;
        String export = esm ? "export const value = " : "exports.value = ";
        String read = esm ? "import { value } from './shared.mjs';" : "const { value } = require('./shared.cjs');";
        writeScript(type, shared, export + "1;");
        writeScript(type, entryA, read + "recordCall('A' + value);");
        writeScript(type, entryC, read + "recordCall('C' + value);");
        writeScript(type, "unrelated.js", "recordCall('unrelated');");
        var calls = new ArrayList<String>();
        try (var root = recordingRoot(calls)) {
            var manager = root.createScriptManager(type);
            manager.discoverScripts();
            manager.loadScripts();
            assertEquals(List.of("A1", "C1", "unrelated"), calls);
            long generation = manager.generationId();
            calls.clear();
            assertTrue(root.reloadFile(type, Path.of(entryA)).success());
            assertEquals(List.of("A1"), calls);
            for (int version = 2; version <= 3; version++) {
                calls.clear();
                writeScript(type, shared, export + version + ";");
                var removed = new ArrayList<String>();
                var result = root.reloadFile(type, Path.of(shared), removed::add);
                assertTrue(result.success(), result::toString);
                assertEquals(List.of("nekojs:server/" + entryA, "nekojs:server/" + entryC,
                        "nekojs:server/" + shared), removed);
                assertEquals(List.of("A" + version, "C" + version), calls);
                assertEquals(generation, result.generation());
            }

            writeScript(type, entryA, "recordCall('independent');");
            assertTrue(root.reloadFile(type, Path.of(entryA)).success());
            calls.clear();
            writeScript(type, shared, export + "4;");
            assertTrue(root.reloadFile(type, Path.of(shared)).success());
            assertEquals(List.of("C4"), calls, "The previous import must no longer select A");
        }
    }

    @Test
    void repairingAnExportRetriesEveryImporterAfterALinkFailure() throws Exception {
        var type = ScriptType.SERVER;
        Path shared = Path.of("shared.mjs");
        writeScript(type, "shared.mjs", "export const value = 1;");
        writeScript(type, "a.mjs", "import { value } from './shared.mjs'; recordCall('A' + value);");
        writeScript(type, "c.mjs", "import { value } from './shared.mjs'; recordCall('C' + value);");
        var calls = new ArrayList<String>();
        try (var root = recordingRoot(calls)) {
            var manager = root.createScriptManager(type);
            manager.discoverScripts();
            manager.loadScripts();
            assertEquals(List.of("A1", "C1"), calls);
            calls.clear();
            writeScript(type, "shared.mjs", "export const renamed = 2;");
            assertFalse(root.reloadFile(type, shared).success());
            assertTrue(calls.isEmpty());
            writeScript(type, "shared.mjs", "export const value = 3;");
            var removed = new ArrayList<String>();
            var fixed = root.reloadFile(type, shared, removed::add);
            assertTrue(fixed.success(), fixed::toString);
            assertEquals(List.of("nekojs:server/a.mjs", "nekojs:server/c.mjs", "nekojs:server/shared.mjs"), removed);
            assertEquals(List.of("A3", "C3"), calls);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"mjs", "cjs"})
    void restoringAMissingModuleRetriesTheImporterThatFailedToReload(String extension) throws Exception {
        var type = ScriptType.SERVER;
        String child = "shared." + extension;
        boolean esm = extension.equals("mjs");
        writeScript(type, child, esm ? "export const value = 1;" : "exports.value = 1;");
        for (String name : List.of("a", "c")) {
            writeScript(type, name + "." + extension, esm
                    ? "import { value } from './shared.mjs'; recordCall('" + name + "' + value);"
                    : "recordCall('" + name + "' + require('./shared.cjs').value);");
        }
        var calls = new ArrayList<String>();
        try (var root = recordingRoot(calls)) {
            var manager = root.createScriptManager(type);
            manager.discoverScripts();
            manager.loadScripts();
            assertEquals(List.of("a1", "c1"), calls);
            calls.clear();
            Files.delete(ScriptTypeEnv.scriptsDir(type).resolve(child));
            assertFalse(root.reloadFile(type, Path.of("a." + extension)).success());
            assertTrue(calls.isEmpty());
            writeScript(type, child, esm ? "export const value = 2;" : "exports.value = 2;");
            var removed = new ArrayList<String>();
            var fixed = root.reloadFile(type, Path.of(child), removed::add);
            assertTrue(fixed.success(), fixed::toString);
            assertEquals(List.of("nekojs:server/a." + extension, "nekojs:server/c." + extension,
                    "nekojs:server/" + child), removed);
            assertEquals(List.of("a2", "c2"), calls);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"mjs", "cjs"})
    void replacingAnEntryDoesNotPrefetchItsDeletedDependency(String extension) throws Exception {
        var type = ScriptType.SERVER;
        String entry = "entry." + extension;
        String child = "old." + extension;
        boolean esm = extension.equals("mjs");
        writeScript(type, child, esm ? "export const value = 1;" : "exports.value = 1;");
        writeScript(type, entry, esm
                ? "import { value } from './old.mjs'; recordCall('old' + value);"
                : "recordCall('old' + require('./old.cjs').value);");
        var calls = new ArrayList<String>();
        try (var root = recordingRoot(calls)) {
            var manager = root.createScriptManager(type);
            manager.discoverScripts();
            manager.loadScripts();
            assertEquals(List.of("old1"), calls);
            Files.delete(ScriptTypeEnv.scriptsDir(type).resolve(child));
            writeScript(type, entry, "recordCall('independent');");
            var replaced = root.reloadFile(type, Path.of(entry));
            assertTrue(replaced.success(), replaced::toString);
            assertEquals(List.of("old1", "independent"), calls);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"server", "server_scripts"})
    void reloadCompletionRoundTripsWhenDirectoryLooksLikeAnAlias(String directory) throws Exception {
        var type = ScriptType.SERVER;
        Path nested = Files.createDirectories(ScriptTypeEnv.scriptsDir(type).resolve(directory));
        try {
            writeScript(type, "a.mjs", "recordCall('root');");
            writeScript(type, directory + "/a.mjs", "recordCall('nested');");
            var calls = new ArrayList<String>();
            try (var root = recordingRoot(calls)) {
                var manager = root.createScriptManager(type);
                manager.discoverScripts();
                manager.loadScripts();
                calls.clear();
                var removed = new ArrayList<String>();
                var completion = ScriptLocator.suggestScriptFiles(type, directory + "/a").getFirst();
                var result = root.reloadFile(type, Path.of(completion), removed::add);
                assertTrue(result.success(), result::toString);
                assertEquals(List.of("nekojs:server/" + directory + "/a.mjs"), removed);
                assertEquals(List.of("nested"), calls);
                assertTrue(ScriptLocator.suggestScriptFiles(type, "").contains("./" + directory + "/"));
                assertEquals(List.of(completion), ScriptLocator.suggestScriptFiles(type, "./" + directory + "/"));
                assertTrue(root.reloadFile(type, Path.of(directory + "/a.mjs")).success());
                assertEquals(List.of("nested", "root"), calls, "Explicit aliases remain backwards compatible");
            }
        } finally {
            Files.deleteIfExists(nested.resolve("a.mjs"));
            Files.deleteIfExists(nested);
        }
    }

    public static final class CancellationFixture {
        public void cancelCurrentContext() throws ReflectiveOperationException {
            var borrowed = Context.getCurrent();
            var field = ScriptManager.class.getDeclaredField("CONTEXT_TO_MANAGER");
            field.setAccessible(true);
            // Only the registered creator wrapper owns the right to cancel its Context.
            for (Object key : ((Map<?, ?>) field.get(null)).keySet()) {
                if (key instanceof Context owner && owner.equals(borrowed)) {
                    owner.close(true);
                    return;
                }
            }
            throw new AssertionError("Current Context has no registered creator wrapper");
        }
    }

    @Test
    void fileReloadThatCancelsTheActiveReportsIsolationFailure() throws Exception {
        Path dir = ScriptTypeEnv.scriptsDir(ScriptType.SERVER);
        Files.createDirectories(dir);
        try (var stream = Files.list(dir)) {
            for (Path path : stream.toList()) Files.deleteIfExists(path);
        }
        writeScript(ScriptType.SERVER, "cancel-good.js", "console.info('good');\n");
        var runtime = new StubPluginRuntime() {
            @Override public Map<String, Binding> bindings(ScriptType type) {
                return Map.of("Cancellation", Binding.of("Cancellation", new CancellationFixture()));
            }
        };
        NekoRuntimeRoot root = newRoot(ScriptEventBridge.EMPTY, SandboxConfig.defaultConfig(), runtime);
        try {
            root.createScriptManager(ScriptType.SERVER).discoverScripts();
            root.scriptManagerOf(ScriptType.SERVER).loadScripts();
            assertFalse(root.isActiveFailed(ScriptType.SERVER), "baseline active must be healthy");
            writeScript(ScriptType.SERVER, "cancel-active.js", "Cancellation.cancelCurrentContext();\n");
            NekoRuntimeRoot.ReloadResult cancelled = assertTimeoutPreemptively(Duration.ofSeconds(60),
                    () -> root.reloadFile(ScriptType.SERVER, Path.of("cancel-active.js")));
            assertTrue(root.isActiveFailed(ScriptType.SERVER), "explicit cancellation isolates the active generation");
            assertFalse(cancelled.success(), "a cancelled active reload must not report success");
            assertEquals(ReloadPhase.FILE, cancelled.phase());
            assertTrue(cancelled.error() != null);
            assertEquals("script evaluation was terminated and the active generation is isolated", cancelled.error().getMessage());
            assertTrue(cancelled.sourceLocation() != null && cancelled.sourceLocation().endsWith("cancel-active.js"));
            String wording = RuntimeCommandResultFormatter.reloadResult(cancelled, root.isActiveFailed(ScriptType.SERVER));
            assertFalse(wording.contains("completed"), wording);
            assertTrue(wording.contains("reload failed"), wording);
            assertTrue(wording.contains("phase=FILE source=cancel-active.js"), wording);
            assertTrue(wording.contains("active generation remains isolated; explicit full reload is required."), wording);
            NekoRuntimeRoot.ReloadResult refused = root.reloadFile(ScriptType.SERVER, Path.of("cancel-good.js"));
            assertFalse(refused.success(), "post-cancellation FILE reload stays refused");
            assertEquals(ReloadPhase.PREPARATION, refused.phase());
            assertTrue(RuntimeCommandResultFormatter.reloadResult(refused, root.isActiveFailed(ScriptType.SERVER))
                    .contains("active generation remains isolated; explicit full reload is required."));
        } finally {
            root.closeSilently();
            Files.deleteIfExists(dir.resolve("cancel-active.js"));
            Files.deleteIfExists(dir.resolve("cancel-good.js"));
        }
    }
}
