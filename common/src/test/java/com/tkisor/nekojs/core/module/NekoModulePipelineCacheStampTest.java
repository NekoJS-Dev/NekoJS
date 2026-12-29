package com.tkisor.nekojs.core.module;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.api.compiler.FrontendSemantics;
import com.tkisor.nekojs.api.compiler.IScriptCompiler;
import com.tkisor.nekojs.api.compiler.ScriptCompileResult;
import com.tkisor.nekojs.api.module.ScriptModule;
import com.tkisor.nekojs.core.compiler.NekoModuleMode;
import com.tkisor.nekojs.core.compiler.ScriptCompilerRegistry;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.error.SourceMapRegistry;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.module.NekoEsmVirtualModuleRegistry;
import com.tkisor.nekojs.core.plugin.ScriptCompilersPoint;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import graal.graalvm.polyglot.Context;
import graal.graalvm.polyglot.Source;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// [NekoModulePipelineCache] must detect rewrites even when file size and modification time
/// stay the same. A different language, compiler revision or module mode also prevents reuse.
class NekoModulePipelineCacheStampTest {

    @BeforeAll
    static void bindPaths() {
        TestPlatformInit.ensureInitialized();
    }

    private NekoModulePipelineCache cache;
    private ScriptCompilerRegistry registry;

    @BeforeEach
    void newCache() {
        registry = ScriptCompilersPoint.createBundledRegistry();
        cache = new NekoModulePipelineCache(
                new NekoModulePipeline(registry, SandboxConfig.defaultConfig()),
                new SourceMapRegistry(NekoJSPaths.get().root()),
                new NekoEsmVirtualModuleRegistry(NekoJSPaths.get().root()), NekoTrustContext.local());
    }

    @AfterEach
    void clearCaches() {
        cache.clear();
    }

    private NekoModulePipelineCache scriptedCache(IScriptCompiler compiler) {
        var compilers = ScriptCompilerRegistry.createRuntimeRegistry();
        compilers.registerFrontend("fixture:pure", "1", "javascript", Set.of(".js"), compiler,
                new FrontendSemantics(FrontendSemantics.JAVASCRIPT_SOURCE, FrontendSemantics.JAVASCRIPT_OUTPUT,
                        Set.of(), FrontendSemantics.CachePolicy.REUSABLE));
        compilers.freeze();
        var modules = new ScriptModuleCatalog.Builder(compilers);
        modules.scopedTo("fixture").register(ScriptModule.builder("fixture:cache")
                .source("fixture.js", "globalThis.builtinRuns = (globalThis.builtinRuns || 0) + 1; builtinRuns;")
                .format(ScriptModule.Format.BOOTSTRAP).frontend("fixture:pure").build());
        return new NekoModulePipelineCache(new NekoModulePipeline(registry, SandboxConfig.defaultConfig()),
                new SourceMapRegistry(NekoJSPaths.get().root()),
                new NekoEsmVirtualModuleRegistry(NekoJSPaths.get().root()), NekoTrustContext.local(), modules.freeze());
    }

    @Test
    void scriptModuleSourcesSurviveSessionCloseWithoutSharingGuestState() {
        AtomicInteger preparations = new AtomicInteger();
        try (var owner = scriptedCache((file, source, options) -> {
            preparations.incrementAndGet();
            return ScriptCompileResult.codeOnly(source);
        })) {
            NekoModulePipelineCache firstSession = owner.openSession();
            Source first = firstSession.prepareScriptModule("fixture:cache").source();
            firstSession.closeSession();
            try (var next = owner.openSession();
                 Context firstContext = Context.create("js");
                 Context secondContext = Context.create("js")) {
                Source second = next.prepareScriptModule("fixture:cache").source();
                assertSame(first, second);
                assertEquals(1, preparations.get());
                assertEquals(1, firstContext.eval(first).asInt());
                assertEquals(2, firstContext.eval(first).asInt());
                assertEquals(1, secondContext.eval(second).asInt());
            }
        }
    }

    @Test
    void scriptModulePreparationRetriesAndRespectsOwnerInvalidation() {
        AtomicInteger attempts = new AtomicInteger();
        var owner = scriptedCache((file, source, options) -> {
            if (attempts.incrementAndGet() == 1) throw new IllegalStateException("Fixture preparation failure");
            return ScriptCompileResult.codeOnly("42");
        });
        try (owner) {
            Assertions.assertThrows(IllegalStateException.class, () -> owner.prepareScriptModule("fixture:cache"));
            var prepared = owner.prepareScriptModule("fixture:cache");
            assertEquals(2, attempts.get());
            owner.clear(ScriptType.TEST);
            assertSame(prepared, owner.prepareScriptModule("fixture:cache"));
            assertEquals(2, attempts.get());
            owner.clear();
            owner.prepareScriptModule("fixture:cache");
            assertEquals(3, attempts.get());
            Assertions.assertThrows(IllegalArgumentException.class, () -> owner.prepareScriptModule("user-script.js"));
            Assertions.assertThrows(IllegalArgumentException.class, () -> owner.prepareScriptModule("unregistered"));
        }
        Assertions.assertThrows(IllegalStateException.class, () -> owner.prepareScriptModule("fixture:cache"));
        assertEquals(3, attempts.get());
    }

    @Test
    void prepareRecompilesWhenOnlyContentChanges() throws Exception {
        Path script = NekoJSPaths.get().testScripts().resolve("stamp_invalidation_test.cjs");
        Files.createDirectories(script.getParent());

        // .cjs takes the native CommonJS branch, so prepared.code() is the original source and old and new
        // content are easy to assert.
        String first = "module.exports = 'AAAA1111';\n";
        String second = "module.exports = 'BBBB2222';\n";
        assertEquals(first.length(), second.length(), "测试前提：两次写入必须等长");

        Files.writeString(script, first);
        try {
            NekoPreparedModule firstPrepared = cache.prepare(script);
            assertTrue(firstPrepared.code().contains("AAAA1111"), "首次 prepare 应编译第一版内容");

            FileTime previousMtime = Files.getLastModifiedTime(script);
            Files.writeString(script, second);
            Files.setLastModifiedTime(script, previousMtime);

            NekoPreparedModule secondPrepared = cache.prepare(script);
            assertTrue(secondPrepared.code().contains("BBBB2222"),
                    "等 mtime+size 但内容不同必须失效旧缓存并重新编译新内容");
            assertNotEquals(firstPrepared.cacheKey(), secondPrepared.cacheKey(),
                    "内容变化必须产生不同 cache key");
        } finally {
            Files.deleteIfExists(script);
        }
    }

    // ---- Path, mode and language identity are part of the observable identity ----

    @Test
    void sameContentAtDifferentPathsCachesIndependently() throws Exception {
        Path dir = NekoJSPaths.get().testScripts();
        Files.createDirectories(dir);
        Path first = dir.resolve("stamp_path_a.cjs");
        Path second = dir.resolve("stamp_path_b.cjs");
        Files.writeString(first, "module.exports = 'PATH';\n");
        Files.writeString(second, "module.exports = 'PATH';\n");
        try {
            NekoPreparedModule preparedA = cache.prepare(first);
            NekoPreparedModule preparedB = cache.prepare(second);
            assertEquals(preparedA.code(), preparedB.code(), "同内容产出同 code");
            assertNotEquals(preparedA.cacheKey(), preparedB.cacheKey(), "不同 sourcePath 必须有不同模块身份 key");

            cache.invalidate(first);
            // Invalidating one entry leaves the other alone: second still hits its old entry, and an unchanged
            // code is the evidence of the hit.
            NekoPreparedModule preparedBAgain = cache.prepare(second);
            assertEquals(preparedB.cacheKey(), preparedBAgain.cacheKey());
            assertTrue(preparedBAgain.code().contains("PATH"));
        } finally {
            Files.deleteIfExists(first);
            Files.deleteIfExists(second);
        }
    }

    @Test
    void samePhysicalFileUsesCanonicalPathIdentity() throws Exception {
        Path script = NekoJSPaths.get().testScripts().resolve("stamp_canonical.cjs");
        Files.createDirectories(script.getParent());
        Files.writeString(script, "module.exports = 'CANONICAL';\n");
        try {
            NekoPreparedModule direct = cache.prepare(script);
            NekoPreparedModule normalized = cache.prepare(script.getParent().resolve(".").resolve(script.getFileName()));
            assertSame(direct, normalized, "等价规范路径应命中同一 prepared 条目");
        } finally {
            Files.deleteIfExists(script);
        }
    }

    @Test
    void sameContentWithDifferentModesCachesSeparately() throws Exception {
        Path dir = NekoJSPaths.get().testScripts();
        Files.createDirectories(dir);
        Path cjs = dir.resolve("stamp_mode.cjs");
        Path mjs = dir.resolve("stamp_mode.mjs");
        Files.writeString(cjs, "module.exports = 1;\n");
        Files.writeString(mjs, "export const value = 1;\n");
        try {
            NekoPreparedModule cjsPrepared = cache.prepare(cjs);
            NekoPreparedModule mjsPrepared = cache.prepare(mjs);

            assertEquals(NekoModuleMode.COMMONJS, cjsPrepared.mode());
            assertEquals(NekoModuleMode.ESM, mjsPrepared.mode());
            assertNotEquals(cjsPrepared.cacheKey(), mjsPrepared.cacheKey(),
                    "mode 变化必须产生不同 cache key");

            cache.clear();
            NekoPreparedModule cjsAgain = cache.prepare(cjs);
            assertEquals(cjsPrepared.cacheKey(), cjsAgain.cacheKey(), "全清后重建 key 稳定");
        } finally {
            Files.deleteIfExists(cjs);
            Files.deleteIfExists(mjs);
        }
    }

    @Test
    void languagePluginReplacementInvalidatesSamePath() throws Exception {
        Path dir = NekoJSPaths.get().testScripts();
        Files.createDirectories(dir);
        registry.registerLanguage("javascript", Set.of(".stamp"), registry.capture(".js").compiler());
        Path script = dir.resolve("stamp_language.stamp");
        String source = "module.exports = 'LANG';\n";
        Files.writeString(script, source);
        try {
            NekoPreparedModule before = cache.prepare(script);
            assertEquals("javascript", before.languageId());

            // The same registry replaces the language for the same extension, as a plugin change would: with
            // the same pipeline and the same cache instance, the language identity change must invalidate the
            // old entry.
            IScriptCompiler legacy = new IScriptCompiler() {
                @Override
                public boolean canCompile(String extension) {
                    return ".stamp".equalsIgnoreCase(extension);
                }

                @Override
                public ScriptCompileResult compile(Path file, String sourceCode, CompileOptions options) {
                    return ScriptCompileResult.codeOnly("// legacy-bridge\n" + sourceCode);
                }
            };
            registry.registerLanguage("legacy-test-js", Set.of(".stamp"), legacy);

            NekoPreparedModule after = cache.prepare(script);
            assertEquals("legacy-test-js", after.languageId());
            assertTrue(after.code().startsWith("// legacy-bridge"), "新语言产物必须生效， was: " + after.code());
            assertNotEquals(before.cacheKey(), after.cacheKey(),
                    "language identity 变化必须产生不同 cache key");
        } finally {
            Files.deleteIfExists(script);
        }
    }

    @Test
    void compilerReplacementWithTheSameLanguageIdInvalidatesTheStamp() throws Exception {
        Path dir = NekoJSPaths.get().testScripts();
        Files.createDirectories(dir);
        Path script = dir.resolve("stamp_same_language_id.stamp");
        Files.writeString(script, "module.exports = 'SAME-ID';\n");
        try {
            IScriptCompiler firstCompiler = compilerWithPrefix("// first-compiler\n");
            registry.registerLanguage("same-id-js", Set.of(".stamp"), firstCompiler);
            NekoPreparedModule before = cache.prepare(script);
            assertTrue(before.code().startsWith("// first-compiler"));

            registry.replaceLanguage("same-id-js", Set.of(".stamp"), compilerWithPrefix("// second-compiler\n"));

            NekoPreparedModule after = cache.prepare(script);
            assertEquals("same-id-js", after.languageId());
            assertTrue(after.code().startsWith("// second-compiler"),
                    "a same-id compiler replacement must not reuse the old prepared module");
            assertNotEquals(before, after);
        } finally {
            Files.deleteIfExists(script);
        }
    }

    @Test
    void compilerCaptureKeepsPluginAndRevisionFromOneRegistryState() throws Exception {
        CountDownLatch lookupEntered = new CountDownLatch(1);
        CountDownLatch releaseLookup = new CountDownLatch(1);
        IScriptCompiler first = new IScriptCompiler() {
            @Override
            public boolean canCompile(String extension) {
                lookupEntered.countDown();
                try {
                    assertTrue(releaseLookup.await(5, TimeUnit.SECONDS));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(interrupted);
                }
                return ".race".equalsIgnoreCase(extension);
            }

            @Override
            public ScriptCompileResult compile(Path file, String sourceCode, CompileOptions options) {
                return ScriptCompileResult.codeOnly(sourceCode);
            }
        };
        registry.registerLanguage("same-race", Set.of(), first);

        var captureFuture = CompletableFuture.supplyAsync(
                () -> registry.capture(".race"));
        assertTrue(lookupEntered.await(5, TimeUnit.SECONDS));
        Thread replacement = new Thread(() -> registry.replaceLanguage(
                "same-race", Set.of(".race"), compilerWithPrefix("// replacement\n")));
        replacement.start();
        releaseLookup.countDown();
        ScriptCompilerRegistry.Capture captured = captureFuture.get(5, TimeUnit.SECONDS);
        replacement.join(5000);

        assertSame(first, captured.compiler(), "capture must retain the compiler it looked up");
        assertNotSame(first, registry.capture(".race").compiler(),
                "the replacement becomes visible only after the atomic capture");
        assertNotEquals(captured.revision(), registry.revision(),
                "the captured revision must not be read after replacement");
    }

    private static IScriptCompiler compilerWithPrefix(String prefix) {
        return new IScriptCompiler() {
            @Override
            public boolean canCompile(String extension) {
                return ".stamp".equalsIgnoreCase(extension);
            }

            @Override
            public ScriptCompileResult compile(Path file, String sourceCode, CompileOptions options) {
                return ScriptCompileResult.codeOnly(prefix + sourceCode);
            }
        };
    }

}
