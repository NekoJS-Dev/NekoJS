package com.tkisor.nekojs.core.module;

import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.api.compiler.ScriptCompileResult;
import com.tkisor.nekojs.core.plugin.ScriptCompilersPoint;

import com.google.gson.JsonParser;
import com.tkisor.nekojs.api.compiler.IScriptCompiler;
import com.tkisor.nekojs.core.compiler.NekoModuleMode;
import com.tkisor.nekojs.core.compiler.ScriptCompilerRegistry;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.error.SourceMapRegistry;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import com.tkisor.nekojs.core.module.cjs.CjsModuleRecord;
import java.io.PrintWriter;
import java.io.StringWriter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Public entry point test for {@link NekoModulePipeline#prepare}.
 *
 * <p>JS, CJS and ESM input produce the right language id, module mode, executable code, a
 * resolvable identity source map and a stable cache key. The prepared module is immutable: it is a
 * record with final components, and tampering changes the key.
 */
class NekoModulePipelinePrepareTest {

    @BeforeAll
    static void bindPlatform() {
        TestPlatformInit.ensureInitialized();
    }

    private static NekoModulePipeline pipeline() {
        ScriptCompilerRegistry registry = ScriptCompilersPoint.createBundledRegistry();
        return new NekoModulePipeline(registry, SandboxConfig.defaultConfig());
    }

    @Test
    void jsPreparesAsCommonJsWithLanguageIdentityAndStableKey() throws Exception {
        NekoModulePipeline pipeline = pipeline();
        String source = "module.exports = 40 + 2;\n";

        NekoPreparedModule first = pipeline.prepare(Path.of("server_scripts/prepare-a.js"), source);
        NekoPreparedModule second = pipeline.prepare(Path.of("server_scripts/prepare-a.js"), source);

        assertEquals("javascript", first.languageId());
        assertEquals(NekoModuleMode.COMMONJS, first.mode());
        assertTrue(first.code().contains("40 + 2"), "code must be executable JS, was: " + first.code());
        assertIdentityMap(first, source);
        assertNotNull(first.sourcePath());
        assertEquals(first.cacheKey(), second.cacheKey(), "same input must produce a stable cache key");
    }

    @Test
    void mjsForcesEsmModeWithDistinctKeyFromCjs() throws Exception {
        NekoModulePipeline pipeline = pipeline();
        String source = "export const value = 7;\n";

        NekoPreparedModule esm = pipeline.prepare(Path.of("server_scripts/prepare-b.mjs"), source);
        NekoPreparedModule cjs = pipeline.prepare(Path.of("server_scripts/prepare-b.cjs"), "module.exports = 7;\n");

        assertEquals("javascript", esm.languageId());
        assertEquals(NekoModuleMode.ESM, esm.mode());
        assertNotNull(esm.esmAst(), "ESM prepared module must carry its AST for the linker");
        assertIdentityMap(esm, source);
        assertEquals(NekoModuleMode.COMMONJS, cjs.mode());
        assertIdentityMap(cjs, "module.exports = 7;\n");
        assertNotEquals(esm.cacheKey(), cjs.cacheKey(), "mode/content change must change the cache key");
    }

    @Test
    void compilerBackedTypescriptPublishesItsActualSourceMap() throws Exception {
        ScriptCompilerRegistry registry = ScriptCompilersPoint.createBundledRegistry();

        NekoModulePipeline pipeline = new NekoModulePipeline(registry, SandboxConfig.defaultConfig());

        NekoPreparedModule prepared = pipeline.prepare(
                Path.of("server_scripts/prepare-map.ts"), "const value: number = 7;\nmodule.exports = value;\n");

        assertEquals("typescript", prepared.languageId());
        assertNotNull(prepared.sourceMap(), "compiler-backed TypeScript must publish its actual map");
        assertTrue(prepared.sourceMap().contains("sourcesContent"), prepared.sourceMap());
    }

    @Test
    void nativeAndLegacyFallbackMapsAlwaysResolveToExistingAuthoredLines() throws Exception {
        NekoModulePipeline pipeline = pipeline();
        String nativeSource = "const first = 1;\nconst second = 2;\n";
        for (String extension : List.of(".js", ".mjs", ".cjs")) {
            String source = extension.equals(".mjs")
                    ? "export const first = 1;\nexport const second = 2;\n"
                    : nativeSource;
            NekoPreparedModule prepared = pipeline.prepare(Path.of("server_scripts/native" + extension), source);
            assertUsableMap(prepared, source, 3);
        }

        ScriptCompilerRegistry registry = ScriptCompilersPoint.createBundledRegistry();
        registry.registerLanguage("legacy-map", Set.of(".legacy"), new IScriptCompiler() {
            @Override
            public boolean canCompile(String extension) {
                return ".legacy".equalsIgnoreCase(extension);
            }

            @Override
            public ScriptCompileResult compile(Path file, String sourceCode, CompileOptions options) {
                return ScriptCompileResult.codeOnly("module.exports = 1;\nmodule.exports = 2;\nmodule.exports = 3;\n");
            }
        });
        NekoPreparedModule legacy = new NekoModulePipeline(registry, SandboxConfig.defaultConfig()).prepare(
                Path.of("server_scripts/legacy.legacy"), "authored first\nauthored second\n");
        assertUsableMap(legacy, "authored first\nauthored second\n", 2);
    }

    @Test
    void preparationRejectsCompilerRegistryReplacementAfterIdentityCapture() {
        ScriptCompilerRegistry registry = ScriptCompilersPoint.createBundledRegistry();
        AtomicBoolean compileStarted = new AtomicBoolean();
        registry.registerLanguage("mutable", Set.of(".mutable"), new IScriptCompiler() {
            @Override
            public boolean canCompile(String extension) {
                return ".mutable".equalsIgnoreCase(extension);
            }

            @Override
            public ScriptCompileResult compile(Path file, String sourceCode, CompileOptions options) {
                if (compileStarted.compareAndSet(false, true)) {
                    registry.replaceLanguage("mutable", Set.of(".mutable"), new IScriptCompiler() {
                        @Override
                        public boolean canCompile(String extension) {
                            return ".mutable".equalsIgnoreCase(extension);
                        }

                        @Override
                        public ScriptCompileResult compile(Path replacementFile, String replacementSource, CompileOptions options) {
                            return ScriptCompileResult.codeOnly("module.exports = 'replacement';\n");
                        }
                    });
                }
                return ScriptCompileResult.codeOnly("module.exports = 'captured';\n");
            }
        });
        NekoModulePipeline pipeline = new NekoModulePipeline(registry, SandboxConfig.defaultConfig());

        Exception failure = assertThrows(Exception.class,
                () -> pipeline.prepare(Path.of("server_scripts/mutable.mutable"), "source"));

        assertStaged(failure, NekoModuleError.Stage.PREPARE, NekoModuleError.OWNER_PREPARATION);
    }

    @Test
    void identifyExposesSourceLanguageAndModeWithoutCompiling() {
        NekoModulePipeline pipeline = pipeline();

        NekoModuleIdentity js = pipeline.identify(Path.of("x/main.js"));
        NekoModuleIdentity mjs = pipeline.identify(Path.of("x/main.mjs"));
        NekoModuleIdentity cjs = pipeline.identify(Path.of("x/main.cjs"));

        assertEquals("javascript", js.languageId());
        assertEquals(NekoModuleMode.AUTO, js.requestedMode());
        assertEquals(NekoModuleMode.ESM, mjs.requestedMode());
        assertEquals(NekoModuleMode.COMMONJS, cjs.requestedMode());
    }

    @Test
    void preparedModuleIsImmutableRecord() throws Exception {
        assertTrue(NekoPreparedModule.class.isRecord(), "NekoPreparedModule must stay a record");
        for (Field field : NekoPreparedModule.class.getDeclaredFields()) {
            if (field.isSynthetic()) {
                continue;
            }
            assertTrue(Modifier.isFinal(field.getModifiers()), "component must be final: " + field.getName());
        }
        NekoPreparedModule module = NekoPreparedModule.commonJs("const a = 1;", null);
        // The dependency table is immutable: Resolution/Cache cannot rewrite the dependency graph input
        // through the record it received.
        assertThrows(UnsupportedOperationException.class,
                () -> module.cjsRecord().staticDependencies().add("evil"));
        // Reflective tampering fails immediately: final components reject reflective writes.
        Field codeField = NekoPreparedModule.class.getDeclaredField("code");
        codeField.setAccessible(true);
        assertThrows(Exception.class, () -> codeField.set(module, "tampered"),
                "反射改写 record 组件必须失败");
    }

    @Test
    void tamperingWithCodeChangesCacheKey() {
        NekoPreparedModule original = NekoPreparedModule.commonJs("javascript", "server_scripts/t.js",
                "module.exports = 1;", null, CjsModuleRecord.EMPTY);
        // A change can only build a new instance, and a new instance always has a different key, so the old
        // key can never point at tampered content.
        NekoPreparedModule tampered = new NekoPreparedModule(original.languageId(), original.sourcePath(),
                "module.exports = 2;", original.sourceMap(), original.mode(), original.esmAst(),
                original.cjsRecord(), original.prependedLineCount(), null);

        assertNotEquals(original.cacheKey(), tampered.cacheKey(),
                "Resolution/Cache tampering with code must change the cache key");
        assertEquals("5409e421dc3dd11e9ccb22a1fbc400bd8f4f3ccef694cea0c27aa2f5662e7564", original.cacheKey(),
                "cache key must equal the documented stable computation");
    }

    @Test
    void stableCacheKeyUsesConstructorDefaults() {
        String expected = "895238440273ff335153dac23bc3d7d6499433e9a1e8f29af1a58146e48ec601";
        assertEquals(expected, preparedKey(null, null, null, null, null));
        assertEquals(expected, preparedKey(null, " ", NekoModuleMode.COMMONJS, "", null));
        assertEquals(expected, preparedKey("", "unknown", NekoModuleMode.COMMONJS, "", ""));
    }

    @Test
    void stableCacheKeyCoversPathLanguageModeCodeAndMap() {
        String keyA = preparedKey("server_scripts/a.js", "javascript", NekoModuleMode.COMMONJS, "code", "map");
        assertEquals(keyA, preparedKey("server_scripts/a.js", "javascript", NekoModuleMode.COMMONJS, "code", "map"));
        assertNotEquals(keyA, preparedKey("server_scripts/b.js", "javascript", NekoModuleMode.COMMONJS, "code", "map"));
        assertNotEquals(keyA, preparedKey("server_scripts/a.js", "typescript", NekoModuleMode.COMMONJS, "code", "map"));
        assertNotEquals(keyA, preparedKey("server_scripts/a.js", "javascript", NekoModuleMode.ESM, "code", "map"));
        assertNotEquals(keyA, preparedKey("server_scripts/a.js", "javascript", NekoModuleMode.COMMONJS, "code!", "map"));
        assertNotEquals(keyA, preparedKey("server_scripts/a.js", "javascript", NekoModuleMode.COMMONJS, "code", "map!"));
    }

    private static String preparedKey(String path, String language, NekoModuleMode mode, String code, String map) {
        return new NekoPreparedModule(language, path, code, map, mode, null, null, 0, null).cacheKey();
    }

    private static void assertIdentityMap(NekoPreparedModule prepared, String authoredSource) {
        assertNotNull(prepared.sourceMap(), "every successful prepared module must publish a source map");
        var root = JsonParser.parseString(prepared.sourceMap()).getAsJsonObject();
        assertEquals(3, root.get("version").getAsInt());
        assertEquals(prepared.sourcePath(), root.getAsJsonArray("sources").get(0).getAsString());
        assertEquals(authoredSource, root.getAsJsonArray("sourcesContent").get(0).getAsString());
        assertTrue(!root.get("mappings").getAsString().isBlank(), "identity map must contain mappings");

        SourceMapRegistry registry = new SourceMapRegistry(NekoJSPaths.get().root());
        registry.register(prepared.sourcePath(), prepared.sourceMap());
        SourceMapRegistry.OriginalPosition mapped = registry.getMappedPosition(prepared.sourcePath(), 1, 0);
        assertEquals(prepared.sourcePath().replace('\\', '/'), mapped.path);
        assertEquals(1, mapped.line);
        assertEquals(authoredSource, mapped.sourceContent);
    }

    private static void assertUsableMap(NekoPreparedModule prepared, String authoredSource, int authoredLineCount) {
        assertNotNull(prepared.sourceMap(), "fallback source map must be non-null");
        var root = JsonParser.parseString(prepared.sourceMap()).getAsJsonObject();
        assertEquals(authoredSource, root.getAsJsonArray("sourcesContent").get(0).getAsString());
        SourceMapRegistry registry = new SourceMapRegistry(NekoJSPaths.get().root());
        registry.register(prepared.sourcePath(), prepared.sourceMap());
        int generatedLineCount = prepared.code().split("\\n", -1).length;
        for (int generatedLine = 1; generatedLine <= generatedLineCount; generatedLine++) {
            SourceMapRegistry.OriginalPosition mapped = registry.getMappedPosition(
                    prepared.sourcePath(), generatedLine, 1);
            assertEquals(prepared.sourcePath().replace('\\', '/'), mapped.path,
                    "generated line must retain authored path: " + generatedLine);
            if (prepared.code().equals(authoredSource)) assertEquals(generatedLine, mapped.line);
            assertTrue(mapped.line >= 1 && mapped.line <= authoredLineCount,
                    "generated line must map to an authored line: " + mapped);
            assertTrue(mapped.column >= 1, "mapped column must be legal: " + mapped);
        }
    }

    @Test
    void unknownExtensionFailsAtPrepareStageWithLocation() {
        NekoModulePipeline pipeline = pipeline();

        Exception failure = assertThrows(Exception.class, () ->
                pipeline.prepare(Path.of("server_scripts/prepare-a.zzz9"), "???"));

        NekoModuleError staged = assertStaged(failure, NekoModuleError.Stage.PREPARE,
                NekoModuleError.OWNER_PREPARATION);
        assertTrue(staged.sourcePath().contains("prepare-a.zzz9"), staged.detail());
    }

    static NekoModuleError assertStaged(Throwable failure, NekoModuleError.Stage stage, String owner) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof NekoModuleError staged
                    && staged.stage() == stage && staged.owner().equals(owner)) {
                return staged;
            }
        }
        throw new AssertionError("Expected NekoModuleError[" + stage + "/" + owner + "] in chain of " + failure
                + ": " + List.of(stackLines(failure)));
    }

    private static String[] stackLines(Throwable failure) {
        StringWriter writer = new StringWriter();
        failure.printStackTrace(new PrintWriter(writer));
        return writer.toString().split("\n");
    }
}
