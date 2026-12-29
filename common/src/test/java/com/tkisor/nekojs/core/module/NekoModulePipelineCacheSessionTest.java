package com.tkisor.nekojs.core.module;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.api.compiler.IScriptCompiler;
import com.tkisor.nekojs.api.compiler.ScriptCompileResult;
import com.tkisor.nekojs.api.event.ScriptBindingSchema;
import com.tkisor.nekojs.core.compiler.NekoSourceMapBuilder;
import com.tkisor.nekojs.core.compiler.ScriptCompilerRegistry;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.error.SourceMapRegistry;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.module.NekoEsmVirtualModuleRegistry;
import com.tkisor.nekojs.core.plugin.ScriptCompilersPoint;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.lang.reflect.Modifier;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Candidate module sessions must be disposable without changing the active session. */
class NekoModulePipelineCacheSessionTest {
    @TempDir
    Path gameDir;

    @Test
    void discardedCandidateKeepsActivePreparedMapAndVirtualSource() throws Exception {
        TestPlatformInit.ensureInitialized(gameDir);
        NekoJSPaths paths = NekoJSPaths.fromGameDir(gameDir);
        ScriptCompilerRegistry compilers = ScriptCompilersPoint.createBundledRegistry();
        NekoModulePipelineCache owner = new NekoModulePipelineCache(
                new NekoModulePipeline(compilers, SandboxConfig.defaultConfig()),
                new SourceMapRegistry(paths.root()), new NekoEsmVirtualModuleRegistry(paths.root()),
                NekoTrustContext.local());
        Path module = paths.serverScripts().resolve("session-probe.mjs");
        Files.createDirectories(module.getParent());
        Files.writeString(module, "export const value = 'old';\n");

        NekoModulePipelineCache active = owner.openSession();
        active.prepare(module);
        Path virtual = Path.of(active.virtualModules().register(
                "server_scripts/session-probe.mjs", "export const value = 'old-virtual';\n"));
        active.sourceMaps().register("server_scripts/session-probe.mjs",
                sourceMap("server_scripts/session-probe.mjs", "old-map"));

        Files.writeString(module, "export const value = 'new';\n");
        NekoModulePipelineCache candidate = owner.openSession();
        try {
            assertTrue(candidate.prepare(module).code().contains("new"));
            Path candidateVirtual = Path.of(candidate.virtualModules().register(
                    "server_scripts/session-probe.mjs", "export const value = 'new-virtual';\n"));
            candidate.sourceMaps().register("server_scripts/session-probe.mjs",
                    sourceMap("server_scripts/session-probe.mjs", "new-map"));

            assertTrue(candidate.virtualModules().source(candidateVirtual).contains("new-virtual"));
            assertEquals("new-map", candidate.sourceMaps()
                    .getMappedPosition("server_scripts/session-probe.mjs", 1, 1).sourceContent);
        } finally {
            candidate.closeSession();
        }

        assertEquals("export const value = 'old-virtual';\n", active.virtualModules().source(virtual));
        assertEquals("old-map", active.sourceMaps()
                .getMappedPosition("server_scripts/session-probe.mjs", 1, 1).sourceContent);

        // Restore the file so the active cache hit is observable independently of the candidate stamp.
        Files.writeString(module, "export const value = 'old';\n");
        assertTrue(active.prepare(module).code().contains("old"));
        assertEquals(1, owner.preparedEntryCount(), "closing a candidate removes only its entries");

        owner.clear();
        assertEquals(0, owner.preparedEntryCount(), "root close/clear releases child sessions");
        NekoModulePipelineCache afterClear = owner.openSession();
        afterClear.closeSession();

        owner.close();
        assertThrows(IllegalStateException.class, owner::openSession,
                "a closed root must reject new generation sessions");
    }

    @Test
    void sessionsKeepExplicitSchemaViewsAndChildrenCannotCreateOwners() throws Exception {
        TestPlatformInit.ensureInitialized(gameDir);
        NekoJSPaths paths = NekoJSPaths.fromGameDir(gameDir);
        NekoModulePipelineCache owner = newCache(paths);
        owner.installActiveBindingSchema(ScriptType.SERVER,
                Map.of("ActiveBinding", new ScriptBindingSchema.BindingMembers(Set.of("active"))), Set.of());
        NekoModulePipelineCache unbound = owner.openSession();
        NekoModulePipelineCache active = owner.openSession(owner.activeBindingSchemaView(ScriptType.SERVER));
        AtomicInteger diagnostics = new AtomicInteger();
        ScriptBindingSchema.View candidateView = new ScriptBindingSchema.View(
                Map.of("CandidateBinding", new ScriptBindingSchema.BindingMembers(Set.of("candidate"))),
                Set.of("candidateGlobal"), diagnostic -> diagnostics.incrementAndGet());
        NekoModulePipelineCache candidate = owner.openSession(ScriptBindingSchema.emptyView());
        try {
            assertTrue(unbound.bindingSchemaView().lookup().isEmpty(),
                    "a session without an explicit generation view must start empty");
            assertTrue(active.bindingSchemaView().lookup().containsKey("ActiveBinding"));
            assertTrue(candidate.bindingSchemaView().lookup().isEmpty(),
                    "candidate preparation before binding installation must not read active schema");

            candidate.installBindingSchemaView(candidateView);
            assertEquals(candidateView, candidate.bindingSchemaView());
            assertThrows(IllegalStateException.class, candidate::openSession,
                    "a child session must not create another runtime owner");
            assertFalse(Modifier.isPublic(NekoModulePipelineCache.class
                    .getDeclaredMethod("closeOwner").getModifiers()),
                    "owner close must not be a public child-cache API");
        } finally {
            unbound.close();
            active.close();
            candidate.close();
            owner.close();
        }
    }

    @Test
    void reusedEntryAnalysisNeverSharesGenerationSchemaOrDiagnosticSink() throws Exception {
        TestPlatformInit.ensureInitialized(gameDir);
        NekoJSPaths paths = NekoJSPaths.fromGameDir(gameDir);
        AtomicInteger activeDiagnostics = new AtomicInteger();
        AtomicInteger candidateDiagnostics = new AtomicInteger();
        var activeView = new ScriptBindingSchema.View(
                Map.of("SessionFixture", new ScriptBindingSchema.BindingMembers(Set.of("missing"))),
                Set.of("console"), diagnostic -> activeDiagnostics.incrementAndGet());
        var candidateView = new ScriptBindingSchema.View(
                Map.of("SessionFixture", new ScriptBindingSchema.BindingMembers(Set.of("valid"))),
                Set.of("console"), diagnostic -> candidateDiagnostics.incrementAndGet());
        Path entry = paths.serverScripts().resolve("entry-schema.js");
        Files.createDirectories(entry.getParent());
        Files.writeString(entry, "SessionFixture.missing();");
        try (NekoModulePipelineCache owner = newCache(paths)) {
            NekoModulePipelineCache active = owner.openSession(activeView);
            try (NekoModulePipelineCache candidate = owner.openSession(candidateView)) {
                active.validateEntryBindings(entry);
                candidate.validateEntryBindings(entry);
                candidate.validateEntryBindings(entry);
                assertEquals(0, activeDiagnostics.get());
                assertEquals(2, candidateDiagnostics.get(), "warm analysis must still report to the current sink");
                candidate.installBindingSchemaView(activeView);
                candidate.validateEntryBindings(entry);
                assertEquals(2, candidateDiagnostics.get());
            }
            active.validateEntryBindings(entry);
            assertEquals(0, activeDiagnostics.get());
            active.close();
            assertThrows(IllegalStateException.class, () -> active.validateEntryBindings(entry));
        }
    }

    @Test
    void transpiledCacheHitsRecheckCurrentSchemaWithoutRecompiling() throws Exception {
        TestPlatformInit.ensureInitialized(gameDir);
        NekoJSPaths paths = NekoJSPaths.fromGameDir(gameDir);
        AtomicInteger compilations = new AtomicInteger();
        AtomicInteger activeDiagnostics = new AtomicInteger();
        AtomicInteger candidateDiagnostics = new AtomicInteger();
        ScriptCompilerRegistry compilers = ScriptCompilersPoint.createBundledRegistry();
        compilers.registerLanguage("javascript", Set.of(".custom"), new IScriptCompiler() {
            public boolean canCompile(String extension) { return ".custom".equals(extension); }
            public ScriptCompileResult compile(Path file, String source, CompileOptions options) {
                compilations.incrementAndGet();
                return ScriptCompileResult.codeOnly("SessionFixture.missing();");
            }
        });
        Path entry = paths.serverScripts().resolve("transpiled.custom");
        Files.createDirectories(entry.getParent());
        Files.writeString(entry, "def authored_only():\n    pass\n");
        var allowed = new ScriptBindingSchema.View(
                Map.of("SessionFixture", new ScriptBindingSchema.BindingMembers(Set.of("missing"))),
                Set.of(), diagnostic -> activeDiagnostics.incrementAndGet());
        var denied = new ScriptBindingSchema.View(
                Map.of("SessionFixture", new ScriptBindingSchema.BindingMembers(Set.of("valid"))),
                Set.of(), diagnostic -> candidateDiagnostics.incrementAndGet());
        try (var owner = new NekoModulePipelineCache(
                new NekoModulePipeline(compilers, SandboxConfig.defaultConfig()),
                new SourceMapRegistry(paths.root()), new NekoEsmVirtualModuleRegistry(paths.root()), NekoTrustContext.local());
             var active = owner.openSession(allowed);
             var candidate = owner.openSession(allowed)) {
            active.prepare(entry);
            candidate.prepare(entry);
            assertEquals(2, compilations.get());
            assertEquals(0, activeDiagnostics.get());
            candidate.installBindingSchemaView(denied);
            candidate.validateEntryBindings(entry);
            candidate.validateEntryBindings(entry);
            active.validateEntryBindings(entry);
            assertEquals(2, candidateDiagnostics.get(), "warm prepared output must use the candidate reporter");
            assertEquals(0, activeDiagnostics.get());
            assertEquals(2, compilations.get(), "entry revalidation must reuse prepared frontend output");
            candidate.installBindingSchemaView(allowed);
            candidate.validateEntryBindings(entry);
            assertEquals(2, candidateDiagnostics.get());
            Files.writeString(entry, "def changed_source():\n    pass\n");
            candidate.validateEntryBindings(entry);
            assertEquals(3, compilations.get(), "source changes invalidate prepared output");
            compilers.registerLanguage("javascript", Set.of(".custom"), new IScriptCompiler() {
                public boolean canCompile(String extension) { return ".custom".equals(extension); }
                public ScriptCompileResult compile(Path file, String source, CompileOptions options) {
                    compilations.incrementAndGet();
                    return ScriptCompileResult.codeOnly("SessionFixture.valid();");
                }
            });
            candidate.installBindingSchemaView(denied);
            candidate.validateEntryBindings(entry);
            assertEquals(4, compilations.get(), "registry revisions invalidate prepared output");
            assertEquals(2, candidateDiagnostics.get());
        }
    }

    @Test
    void disabledEntryValidationDoesNotReadOrPrepareButStillChecksSessionLiveness() throws Exception {
        TestPlatformInit.ensureInitialized(gameDir);
        NekoJSPaths paths = NekoJSPaths.fromGameDir(gameDir);
        SandboxConfig disabled = new SandboxConfig(false, false, false, false, true, true, false, false);
        try (var owner = new NekoModulePipelineCache(
                new NekoModulePipeline(ScriptCompilersPoint.createBundledRegistry(), disabled),
                new SourceMapRegistry(paths.root()), new NekoEsmVirtualModuleRegistry(paths.root()), NekoTrustContext.local())) {
            var session = owner.openSession();
            Path missing = paths.serverScripts().resolve("not-present.custom");
            session.validateEntryBindings(missing);
            assertEquals(0, owner.preparedEntryCount());
            session.close();
            assertThrows(IllegalStateException.class, () -> session.validateEntryBindings(missing));
        }
    }

    @Test
    void composeRewrittenSourceMapHandlesLargeMultilineAndCrlfInputs() throws Exception {
        TestPlatformInit.ensureInitialized(gameDir);
        NekoJSPaths paths = NekoJSPaths.fromGameDir(gameDir);
        try (NekoModulePipelineCache owner = newCache(paths)) {
            String originalPrefix = "import { a } from './dep.js';\r\n";
            String rewrittenPrefix = "import { a } from './virtual/dep.js';\r\n/* injected */\r\n";
            int bodyLines = 4_000;
            String body = "const v = 1;\r\n".repeat(bodyLines) + "const tail = a;\r\n";
            String originalCode = originalPrefix + body;
            String rewrittenCode = rewrittenPrefix + body;

            String originalMap = NekoSourceMapBuilder.identity(
                    Path.of("server_scripts/large.mjs"), originalCode, originalCode);
            NekoPreparedModule prepared = NekoPreparedModule.esm(
                    "javascript", "server_scripts/large.mjs", originalCode, originalMap, null);
            List<NekoModulePipelineCache.RewriteSpan> spans = List.of(
                    new NekoModulePipelineCache.RewriteSpan(0, originalPrefix.length(), 0, rewrittenPrefix.length()));

            String composed = assertTimeoutPreemptively(Duration.ofSeconds(5),
                    () -> owner.composeRewrittenSourceMap(prepared, rewrittenCode, spans));
            SourceMapRegistry registry = new SourceMapRegistry(paths.root());
            registry.register("server_scripts/large.mjs", composed);

            // Rewritten prefix added 1 extra line, so tail line shifts by +1 in generated code
            // while still mapping back to its original 1-based line (1 + bodyLines + 1).
            int expectedOriginalTailLine = 1 + bodyLines + 1;
            int generatedTailLine = expectedOriginalTailLine + 1;
            SourceMapRegistry.OriginalPosition mapped = registry.getMappedPosition(
                    "server_scripts/large.mjs", generatedTailLine, 6);
            assertEquals(expectedOriginalTailLine, mapped.line,
                    "tail line after multiline CRLF rewrite must map back to its authored line");
            assertEquals(6, mapped.column, "column on unchanged CRLF tail line must be preserved");
        }
    }

    private static String sourceMap(String source, String content) {
        return "{\"version\":3,\"sources\":[\"" + source + "\"],"
                + "\"sourcesContent\":[\"" + content + "\"],\"names\":[],\"mappings\":\"AAAA\"}";
    }

    private static NekoModulePipelineCache newCache(NekoJSPaths paths) {
        return new NekoModulePipelineCache(
                new NekoModulePipeline(ScriptCompilersPoint.createBundledRegistry(), SandboxConfig.defaultConfig()),
                new SourceMapRegistry(paths.root()), new NekoEsmVirtualModuleRegistry(paths.root()),
                NekoTrustContext.local());
    }
}
