package com.tkisor.nekojs.core.error;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.compiler.NekoModuleMode;
import com.tkisor.nekojs.core.compiler.ScriptCompilerRegistry;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.lifecycle.NekoReloadException;
import com.tkisor.nekojs.core.lifecycle.ReloadFailureReport;
import com.tkisor.nekojs.core.lifecycle.ReloadPhase;
import com.tkisor.nekojs.core.module.NekoModuleError;
import com.tkisor.nekojs.core.module.NekoModulePipeline;
import com.tkisor.nekojs.core.module.NekoModulePipelineCache;
import com.tkisor.nekojs.core.module.NekoTrustContext;
import com.tkisor.nekojs.core.module.esm.NekoEsmDiagnostic;
import com.tkisor.nekojs.core.module.esm.NekoEsmLinkException;
import com.tkisor.nekojs.core.module.NekoEsmVirtualModuleRegistry;
import com.tkisor.nekojs.network.ErrorSummaryDTO;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import graal.graalvm.polyglot.Context;
import graal.graalvm.polyglot.PolyglotException;
import graal.graalvm.polyglot.Source;
import graal.graalvm.polyglot.proxy.ProxyExecutable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The frozen diagnostic record: phase and owner classification for representative failures,
 * source-map projection back to the authored source with module identity and cache revision, and
 * the shared user-visible projections (the summary DTO and the open action payload).
 */
class ScriptDiagnosticRecordTest {

    @BeforeAll
    static void bindPaths() {
        TestPlatformInit.ensureInitialized();
    }

    private DefaultErrorTracker tracker;
    private NekoJSPaths paths;

    @BeforeEach
    void newTracker() {
        TestPlatformInit.ensureInitialized();
        paths = NekoJSPaths.get();
        tracker = new DefaultErrorTracker(paths, SandboxConfig.defaultConfig());
    }

    // ---- Source-map phase mapping ----

    @Test
    void mappedExecutionErrorKeepsOriginalSourceModuleIdentityAndCacheRevision() throws Exception {
        SourceMapRegistry maps = new SourceMapRegistry(paths.root());
        // Generated line 2 maps back to authored line 5 of the original TS source.
        maps.register("server_scripts/gen.js",
                "{\"version\":3,\"sources\":[\"server_scripts/authored.ts\"],\"sourcesContent\":[null],"
                        + "\"names\":[],\"mappings\":\"AAAA;AAIA\"}",
                0, "cache-key-rev-1");
        NekoModulePipelineCache cache = newCache(maps);
        try (Context context = Context.newBuilder("js").allowAllAccess(true).build()) {
            tracker.activateModuleViews(ScriptType.SERVER, context, cache, 2L);

            PolyglotException failure = throwingPolyglot(context, "server_scripts/gen.js");
            tracker.recordCallbackError(context, ScriptType.SERVER, "event", failure);

            ScriptError error = onlyError();
            ScriptDiagnosticRecord record = error.diagnostic();
            assertEquals(DiagnosticPhase.EXECUTION, record.phase());
            assertEquals(NekoModuleError.OWNER_EXECUTION, record.owner());
            assertEquals(2L, record.generation());
            assertEquals("server_scripts/authored.ts", record.sourcePath(),
                    "the mapped position must point at the original authored source");
            assertEquals(5, record.line(), "the original authored line must survive the mapping");
            assertTrue(record.column() > 0);
            assertEquals("server_scripts/gen.js", record.moduleIdentity(),
                    "the executing generated module identity must be kept next to the mapped source");
            assertEquals("cache-key-rev-1", record.cacheRevision(),
                    "the cache revision of the prepared module that produced the mapping must be retained");
        } finally {
            cache.close();
        }
    }

    @Test
    void stagedExecutionPositionAlsoDrivesConciseLogsAndDeduplication() throws Exception {
        try (Context context = Context.newBuilder("js").allowAllAccess(true).build()) {
            String authored = "server_scripts/broken.ts";
            NekoModuleError failure = NekoModuleError.execute("server_scripts/gen.js", authored, 3, 7,
                    "mapped failure", throwingPolyglot(context, "server_scripts/gen.js"));
            tracker.recordCallbackError(context, ScriptType.SERVER, "event", failure);
            tracker.recordCallbackError(context, ScriptType.SERVER, "event", failure);
            ScriptError error = onlyError();
            assertEquals(2, error.getOccurrenceCount());
            assertEquals(authored, error.diagnostic().sourcePath());
            assertEquals(3, error.diagnostic().line());
            assertEquals(7, error.diagnostic().column());
            String concise = error.getConciseDetailText();
            assertTrue(concise.contains(authored + ":3:7"), concise);
            assertTrue(concise.contains("(" + authored + ":3)"), concise);
        }
    }

    @Test
    void recordIsFrozenAgainstLaterRegistryAndOccurrenceMutations() throws Exception {
        SourceMapRegistry maps = new SourceMapRegistry(paths.root());
        maps.register("server_scripts/gen.js",
                "{\"version\":3,\"sources\":[\"server_scripts/authored.ts\"],\"sourcesContent\":[null],"
                        + "\"names\":[],\"mappings\":\"AAAA;AAIA\"}",
                0, "cache-key-rev-1");
        NekoModulePipelineCache cache = newCache(maps);
        try (Context context = Context.newBuilder("js").allowAllAccess(true).build()) {
            tracker.activateModuleViews(ScriptType.SERVER, context, cache, 2L);
            PolyglotException failure = throwingPolyglot(context, "server_scripts/gen.js");
            tracker.recordCallbackError(context, ScriptType.SERVER, "event", failure);
            ScriptError error = onlyError();
            ScriptDiagnosticRecord frozen = error.diagnostic();

            // External state mutates after record creation: first the same error arrives
            // again (dedup increments the occurrence count on the stored instance) ...
            tracker.recordCallbackError(context, ScriptType.SERVER, "event", failure);
            assertTrue(error.getOccurrenceCount() > 1,
                    "the external occurrence state must have mutated for this test to discriminate");
            // ... then the mapping is replaced with a different authored source and cache key.
            maps.register("server_scripts/gen.js",
                    "{\"version\":3,\"sources\":[\"server_scripts/rewritten.ts\"],\"sourcesContent\":[null],"
                            + "\"names\":[],\"mappings\":\"AAAA\"}",
                    0, "cache-key-rev-2");

            assertSame(frozen, error.diagnostic(),
                    "diagnostic() must keep returning the record frozen at creation, never re-derive it");
            assertEquals("server_scripts/authored.ts", frozen.sourcePath());
            assertEquals(5, frozen.line());
            assertEquals("cache-key-rev-1", frozen.cacheRevision());
        } finally {
            cache.close();
        }
    }

    // ---- phase matrix: representative failures classify with phase and owner ----

    @Test
    void prepareStageErrorClassifiesAsPrepareWithPreparationOwner() {
        NekoModuleError prepare = NekoModuleError.prepare("server_scripts/broken.ts", "typescript",
                NekoModuleMode.ESM, 4, 7, "SyntaxError: unexpected token", null);
        tracker.recordCallbackError(ScriptType.SERVER, "prepare", new IOException(prepare.detail(), prepare));

        ScriptDiagnosticRecord record = onlyError().diagnostic();
        assertEquals(DiagnosticPhase.PREPARE, record.phase());
        assertEquals(NekoModuleError.OWNER_PREPARATION, record.owner());
        assertEquals("server_scripts/broken.ts", record.sourcePath());
        assertEquals(4, record.line());
        assertEquals(7, record.column());
        assertNotNull(record.cause());
        assertFalse(record.cause().isBlank());
    }

    @Test
    void trustDenialClassifiesAsTrustWithPackTrustOwner() {
        NekoModuleError denied = NekoModuleError.denied("packs/remote/server_scripts/entry.js", "javascript",
                NekoModuleMode.ESM, null, "no explicit authorization for this remote source");
        tracker.recordCallbackError(ScriptType.SERVER, "prepare", new IOException(denied.detail(), denied));

        ScriptDiagnosticRecord record = onlyError().diagnostic();
        assertEquals(DiagnosticPhase.TRUST, record.phase());
        assertEquals(NekoModuleError.OWNER_PACK_TRUST, record.owner());
        assertEquals("packs/remote/server_scripts/entry.js", record.sourcePath());
    }

    @Test
    void resolveAndLinkErrorsClassifyAsResolveLinkWithResolutionOwner() {
        NekoModuleError resolve = NekoModuleError.resolve("server_scripts/entry.mjs", "./ghost.mjs",
                new IOException("Cannot resolve module: ./ghost.mjs"));
        tracker.recordCallbackError(ScriptType.SERVER, "prepare", new IOException(resolve.detail(), resolve));
        ScriptDiagnosticRecord record = onlyError().diagnostic();
        assertEquals(DiagnosticPhase.RESOLVE_LINK, record.phase());
        assertEquals(NekoModuleError.OWNER_RESOLUTION_CACHE, record.owner());
        assertEquals("server_scripts/entry.mjs", record.sourcePath());
        assertEquals("./ghost.mjs", record.moduleIdentity());

        tracker.clearAll();
        NekoEsmLinkException link = new NekoEsmLinkException(new NekoEsmDiagnostic(
                paths.root().resolve("server_scripts/linked.mjs"), null, 12, 3, "unresolved export 'x'"));
        tracker.recordCallbackError(ScriptType.SERVER, "prepare", link);
        ScriptDiagnosticRecord linkRecord = onlyError().diagnostic();
        assertEquals(DiagnosticPhase.RESOLVE_LINK, linkRecord.phase());
        assertEquals(NekoModuleError.OWNER_RESOLUTION_CACHE, linkRecord.owner());
        assertTrue(linkRecord.sourcePath().replace('\\', '/').endsWith("server_scripts/linked.mjs"),
                linkRecord.sourcePath());
        assertEquals(12, linkRecord.line());
        assertEquals(3, linkRecord.column());
    }

    @Test
    void cacheStageErrorClassifiesAsCache() {
        NekoModuleError cache = NekoModuleError.cache("server_scripts/stale.ts",
                "Cannot stamp module source: read failed", null);
        tracker.recordCallbackError(ScriptType.SERVER, "prepare", new IOException(cache.detail(), cache));

        ScriptDiagnosticRecord record = onlyError().diagnostic();
        assertEquals(DiagnosticPhase.CACHE, record.phase());
        assertEquals(NekoModuleError.OWNER_RESOLUTION_CACHE, record.owner());
        assertEquals("server_scripts/stale.ts", record.sourcePath());
    }

    @Test
    void syntaxErrorPolyglotClassifiesAsPrepare() {
        try (Context context = Context.newBuilder("js").allowAllAccess(true).build()) {
            PolyglotException syntaxError = syntaxPolyglot(context);
            tracker.recordCallbackError(context, ScriptType.SERVER, "event", syntaxError);

            ScriptDiagnosticRecord record = onlyError().diagnostic();
            assertEquals(DiagnosticPhase.PREPARE, record.phase(),
                    "a guest syntax error is a prepare-phase failure even when raised at eval time");
            assertEquals(NekoModuleError.OWNER_PREPARATION, record.owner());
        }
    }

    @Test
    void externallyCancelledEvaluationKeepsTerminationDiagnostic() throws Exception {
        Context context = Context.newBuilder("js").allowAllAccess(true).build();
        try {
            CountDownLatch entered = new CountDownLatch(1);
            long started = System.nanoTime();
            context.getBindings("js").putMember("TestLoop", (ProxyExecutable) arguments -> {
                entered.countDown();
                return System.nanoTime() - started < TimeUnit.SECONDS.toNanos(10);
            });
            ExecutorService canceller = Executors.newSingleThreadExecutor(r -> {
                Thread thread = new Thread(r, "diagnostic-context-canceller");
                thread.setDaemon(true);
                return thread;
            });
            Future<?> cancellation = canceller.submit(() -> {
                assertTrue(entered.await(30, TimeUnit.SECONDS),
                        "evaluation must begin before external cancellation");
                context.close(true);
                return null;
            });
            PolyglotException cancelled;
            try {
                cancelled = assertThrows(PolyglotException.class,
                        () -> context.eval("js", "while (TestLoop()) {}"));
            } finally {
                try {
                    cancellation.get(30, TimeUnit.SECONDS);
                } finally {
                    canceller.shutdownNow();
                }
            }
            assertTrue(cancelled.isCancelled(), "external close must cancel the guest evaluation");

            tracker.recordCallbackError(ScriptType.SERVER, "event", cancelled);
            ScriptDiagnosticRecord record = onlyError().diagnostic();
            assertEquals(DiagnosticPhase.WATCHDOG, record.phase());
            assertEquals(ScriptDiagnosticRecord.OWNER_WATCHDOG, record.owner());
        } finally {
            try {
                context.close(true);
            } catch (PolyglotException terminal) {
                if (!terminal.isCancelled()) throw terminal;
            }
        }
    }

    @Test
    void reloadFailureProjectsAsReloadCancelRecord() {
        ReloadFailureReport report = new ReloadFailureReport(ScriptType.SERVER, 8L, ReloadPhase.EXECUTION,
                "server_scripts/entry.js", "ScriptManager[SERVER]", "script-execution",
                new IllegalStateException("boom"));
        ScriptDiagnosticRecord record = ScriptDiagnosticRecord.ofReloadFailure(
                new NekoReloadException(report));

        assertEquals(DiagnosticPhase.RELOAD_CANCEL, record.phase());
        assertEquals(ScriptDiagnosticRecord.OWNER_RUNTIME_RELOAD, record.owner());
        assertEquals(8L, record.generation());
        assertEquals(ScriptType.SERVER, record.scriptType());
        assertEquals("server_scripts/entry.js", record.sourcePath());
        assertTrue(record.recordedDuringCandidate(), "reload failures are observed on the candidate side");
    }

    @Test
    void cyclicCausesKeepTheLastNonBlankMessageAndDeduplicate() {
        IOException outer = new IOException("wrapper");
        IllegalStateException detail = new IllegalStateException("detail", new IOException("  ", outer));
        outer.initCause(detail);

        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            tracker.recordCallbackError(ScriptType.SERVER, "preflight-validator", outer);
            tracker.recordCallbackError(ScriptType.SERVER, "preflight-validator", outer);
        });
        ScriptError error = onlyError();
        assertEquals(2, error.getOccurrenceCount());
        assertEquals(DiagnosticPhase.PREPARE, error.diagnostic().phase());
        assertEquals("detail", error.diagnostic().message());
        assertEquals("IllegalStateException: detail", error.diagnostic().cause());
    }

    @Test
    void distinctEqualWrappersDoNotHideTheUnderlyingError() {
        class Wrapper extends IOException {
            Wrapper(Throwable cause) { super("wrapper", cause); }
            @Override public boolean equals(Object other) { return other instanceof Wrapper; }
            @Override public int hashCode() { return 1; }
        }
        try (Context context = Context.newBuilder("js").allowAllAccess(true).build()) {
            PolyglotException syntax = syntaxPolyglot(context);
            Throwable wrapped = new Wrapper(new Wrapper(syntax));
            assertSame(syntax, ScriptDiagnostics.findPolyglot(wrapped));
            tracker.recordCallbackError(context, ScriptType.SERVER, "event", wrapped);
            ScriptError error = onlyError();
            assertEquals(DiagnosticPhase.PREPARE, error.diagnostic().phase());
            assertEquals(syntax.getMessage(), error.getErrorMessage());
        }
    }

    @Test
    void causeSummaryStillBoundsLongMessagesAndIgnoresBlankInnerCauses() {
        IOException wrapper = new IOException("x".repeat(300), new IllegalArgumentException(" "));
        String summary = ScriptDiagnostics.boundedCause(wrapper);
        assertEquals(240, summary.length());
        assertTrue(summary.startsWith("IOException: x"));
        assertTrue(summary.endsWith("..."));
        assertEquals("unknown", ScriptDiagnostics.boundedCause(null));
    }

    // ---- shared projections ----

    @Test
    void summaryDtoProjectionCarriesTheFrozenCoreFields() throws Exception {
        try (Context context = Context.newBuilder("js").allowAllAccess(true).build()) {
            tracker.recordCallbackError(context, ScriptType.SERVER, "event",
                    throwingPolyglot(context, "server_scripts/boom.js"));
            ScriptError error = onlyError();
            ScriptDiagnosticRecord record = error.diagnostic();
            assertEquals("server_scripts/boom.js", record.sourcePath());

            ErrorSummaryDTO dto = record.toErrorSummary(error.getOccurrenceCount(),
                    error.getDisplayPath(), error.getErrorMessage(), error.getFullDetailText());
            assertEquals(record.errorId(), dto.id());
            assertEquals(error.getDisplayPath(), dto.path());
            assertEquals(record.line(), dto.line());
            assertEquals(error.getOccurrenceCount(), dto.count());
            assertEquals(error.getErrorMessage(), dto.message());
            assertEquals(error.getFullDetailText(), dto.fullDetails());
        }
    }

    @Test
    void openActionPayloadIsParseableAndRoundTrips() throws Exception {
        try (Context context = Context.newBuilder("js").allowAllAccess(true).build()) {
            tracker.recordCallbackError(context, ScriptType.SERVER, "event",
                    throwingPolyglot(context, "server_scripts/boom.js"));
            ScriptDiagnosticRecord record = onlyError().diagnostic();

            DiagnosticOpenAction action = record.openAction();
            assertNotNull(action, "an error with a real source path must yield an open action");
            assertEquals(ScriptType.SERVER, action.scriptType());
            assertEquals(record.owner(), action.owner());
            assertEquals(record.generation(), action.generation());
            assertEquals(record.sourcePath(), action.sourcePath());
            assertEquals(record.line(), action.line());
            assertEquals(record.column(), action.column());

            String payload = action.payload();
            DiagnosticOpenAction parsed = DiagnosticOpenAction.parse(payload);
            assertEquals(action, parsed, "the payload must round-trip through its parseable form: " + payload);
            assertTrue(payload.contains("type=server"), payload);
            assertTrue(payload.contains("source=server_scripts/boom.js"), payload);
        }
    }

    @Test
    void unknownSourcePathYieldsNoOpenAction() {
        tracker.recordCallbackError(ScriptType.SERVER, "event",
                new RuntimeException("no location available"));
        ScriptDiagnosticRecord record = onlyError().diagnostic();
        assertNull(record.sourcePath(), "an error without a resolvable location has no source path");
        assertNull(record.openAction(), "unknown placeholder paths must not produce an open action");
    }

    // ---- helpers ----

    private ScriptError onlyError() {
        assertEquals(1, tracker.getErrorCount(), "exactly one public error is expected");
        return tracker.getAllErrors().iterator().next();
    }

    private static NekoEsmLinkException esmError(int line, int column, String message) {
        return new NekoEsmLinkException(new NekoEsmDiagnostic(
                null, null, line, column, message));
    }

    private static PolyglotException throwingPolyglot(Context context, String sourceName) throws Exception {
        try {
            context.eval(Source.newBuilder("js", ";\nthrow new Error('mapped failure');", sourceName).build());
            throw new AssertionError("expected PolyglotException");
        } catch (PolyglotException e) {
            return e;
        }
    }

    private static PolyglotException syntaxPolyglot(Context context) {
        try {
            context.eval("js", "function broken( {");
            throw new AssertionError("expected a syntax error");
        } catch (PolyglotException e) {
            return e;
        }
    }

    private NekoModulePipelineCache newCache(SourceMapRegistry maps) {
        return new NekoModulePipelineCache(
                new NekoModulePipeline(ScriptCompilerRegistry.createRuntimeRegistry(), SandboxConfig.defaultConfig()),
                maps, new NekoEsmVirtualModuleRegistry(paths.root()), NekoTrustContext.local());
    }
}
