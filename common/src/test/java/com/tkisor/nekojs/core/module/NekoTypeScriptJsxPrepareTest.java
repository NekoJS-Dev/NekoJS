package com.tkisor.nekojs.core.module;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.tkisor.nekojs.api.compiler.IScriptCompiler;
import com.tkisor.nekojs.core.compiler.NekoBuiltinCompilers;
import com.tkisor.nekojs.core.compiler.NekoModuleMode;
import com.tkisor.nekojs.core.compiler.ScriptCompilerRegistry;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.error.SourceMapRegistry;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers {@link NekoModulePipelineCache#prepare} for .ts, .jsx and .tsx: each file gets the right
 * language id, module mode, executable code and a usable source map; prepare-stage syntax and
 * transform errors carry the original authored file, line and column; a change to the source,
 * language or mode invalidates the cache key.
 *
 * <p>Assertions check observable results at the top-level caller (prepared module fields, exception
 * object fields, cache key), not private AST layout.
 */
class NekoTypeScriptJsxPrepareTest {

    @TempDir
    Path gameDir;

    private NekoJSPaths paths;
    private ScriptCompilerRegistry compilers;
    private NekoModulePipelineCache cache;

    @BeforeEach
    void setUp() throws Exception {
        TestPlatformInit.ensureInitialized(gameDir);
        paths = pathsFor(gameDir);
        Files.createDirectories(paths.serverScripts());
        compilers = ScriptCompilerRegistry.createRuntimeRegistry();
        compilers.register(NekoBuiltinCompilers.TYPESCRIPT_LANGUAGE);
        compilers.register(NekoBuiltinCompilers.JSX_LANGUAGE);
        compilers.register(NekoBuiltinCompilers.TSX_LANGUAGE);
        cache = new NekoModulePipelineCache(
                new NekoModulePipeline(compilers, SandboxConfig.defaultConfig()),
                new SourceMapRegistry(paths.root()), new NekoEsmVirtualModuleRegistry(paths.root()),
                NekoTrustContext.local());
    }

    private Path write(String name, String source) throws IOException {
        Path file = paths.serverScripts().resolve(name);
        Files.createDirectories(file.getParent());
        Files.writeString(file, source);
        return file;
    }

    // ---- Language id, mode, code and source map ----

    @Test
    void typescriptJsxAndTsxPublishLanguageModeCodeAndUsableMap() throws Exception {
        String tsSource = "interface Named { name: string }\n"
                + "const value: number = 41 + 1;\n"
                + "export const answer: number = value;\n"
                + "export const label: Named = { name: 'ts' };\n";
        NekoPreparedModule ts = cache.prepare(write("prepare/ident.ts", tsSource));
        assertEquals("typescript", ts.languageId());
        assertEquals(NekoModuleMode.ESM, ts.mode());
        assertTrue(ts.code().contains("41 + 1"), ts.code());
        assertFalse(ts.code().contains(": number"), "annotations must be erased: " + ts.code());
        assertUsableMap(ts, tsSource);

        String jsxSource = "const view = <div id=\"x\">{1 + 1}</div>;\nmodule.exports = view;\n";
        NekoPreparedModule jsx = cache.prepare(write("prepare/ident.jsx", jsxSource));
        assertEquals("jsx", jsx.languageId());
        assertEquals(NekoModuleMode.COMMONJS, jsx.mode());
        assertTrue(jsx.code().contains("__nekoJsxFactory('div'"), jsx.code());
        assertFalse(jsx.code().contains("<div"), "JSX must be lowered: " + jsx.code());
        assertUsableMap(jsx, jsxSource);

        String tsxSource = "interface Props { id: string }\n"
                + "const props: Props = { id: 'tsx' };\n"
                + "const view = <div id={props.id}>{2 + 2}</div>;\n"
                + "module.exports = view;\n";
        NekoPreparedModule tsx = cache.prepare(write("prepare/ident.tsx", tsxSource));
        assertEquals("tsx", tsx.languageId(), "tsx must keep its own language identity, not collapse into jsx");
        assertEquals(NekoModuleMode.COMMONJS, tsx.mode());
        assertTrue(tsx.code().contains("__nekoJsxFactory('div'"), tsx.code());
        assertFalse(tsx.code().contains(": Props"), "tsx annotations must be erased: " + tsx.code());
        assertFalse(tsx.code().contains("<div"), "tsx JSX must be lowered: " + tsx.code());
        assertUsableMap(tsx, tsxSource);
    }

    @Test
    void jsxAndTsxStayDistinctLanguageIdentitiesForTheSameExtensionFamily() throws Exception {
        NekoModulePipeline pipeline = new NekoModulePipeline(compilers, SandboxConfig.defaultConfig());

        assertEquals("jsx", pipeline.identify(paths.serverScripts().resolve("a.jsx")).languageId());
        assertEquals("tsx", pipeline.identify(paths.serverScripts().resolve("a.tsx")).languageId());
        assertEquals(NekoModuleMode.AUTO, pipeline.identify(paths.serverScripts().resolve("a.tsx")).requestedMode());
        assertEquals(NekoModuleMode.ESM, pipeline.identify(paths.serverScripts().resolve("a.mjs")).requestedMode());
        assertEquals(NekoModuleMode.COMMONJS, pipeline.identify(paths.serverScripts().resolve("a.cjs")).requestedMode());
    }

    // ---- Prepare-stage failures carry authored file, line and column ----

    @Test
    void typescriptTransformErrorCarriesAuthoredFileLineAndColumn() throws Exception {
        Path file = write("prepare/decorator.ts", "class Plain { }\n@Component\nclass Decorated { }\n");

        Exception failure = assertThrows(Exception.class, () -> cache.prepare(file));

        NekoModuleError staged = NekoModulePipelinePrepareTest.assertStaged(
                failure, NekoModuleError.Stage.PREPARE, NekoModuleError.OWNER_PREPARATION);
        assertTrue(staged.sourcePath().replace('\\', '/').endsWith("prepare/decorator.ts"), staged.detail());
        assertEquals(2, staged.sourceLine(), staged.detail());
        assertEquals(1, staged.sourceColumn(), staged.detail());
    }

    @Test
    void jsxAndTsxStructureErrorsCarryAuthoredFileLineAndColumn() throws Exception {
        Path jsx = write("prepare/mismatch.jsx",
                "const ok = 1;\nconst bad = <div>\n  </span>;\n");
        NekoModuleError jsxError = NekoModulePipelinePrepareTest.assertStaged(
                assertThrows(Exception.class, () -> cache.prepare(jsx)),
                NekoModuleError.Stage.PREPARE, NekoModuleError.OWNER_PREPARATION);
        assertTrue(jsxError.sourcePath().replace('\\', '/').endsWith("prepare/mismatch.jsx"), jsxError.detail());
        assertEquals(3, jsxError.sourceLine(), jsxError.detail());
        assertEquals(3, jsxError.sourceColumn(), jsxError.detail());

        Path tsx = write("prepare/mismatch.tsx",
                "const ok: number = 1;\nconst bad: unknown = <div>\n  </span>;\n");
        NekoModuleError tsxError = NekoModulePipelinePrepareTest.assertStaged(
                assertThrows(Exception.class, () -> cache.prepare(tsx)),
                NekoModuleError.Stage.PREPARE, NekoModuleError.OWNER_PREPARATION);
        assertTrue(tsxError.sourcePath().replace('\\', '/').endsWith("prepare/mismatch.tsx"), tsxError.detail());
        assertEquals(3, tsxError.sourceLine(), tsxError.detail());
        assertEquals(3, tsxError.sourceColumn(), tsxError.detail());
    }

    // ---- Cache key invalidation and observable hits ----

    @Test
    void unchangedTsJsxTsxInputsHitTheSamePreparedIdentity() throws Exception {
        for (String name : new String[]{"hit.ts", "hit.jsx", "hit.tsx"}) {
            Path file = write("prepare/" + name, hitSource(name));
            NekoPreparedModule first = cache.prepare(file);
            NekoPreparedModule second = cache.prepare(file);
            assertEquals(first.cacheKey(), second.cacheKey(), name + " must be a stable cache hit");
            assertEquals(first.languageId(), second.languageId());
        }
    }

    @Test
    void contentLanguageAndModeChangesInvalidateTsJsxTsxEntries() throws Exception {
        Path tsx = write("prepare/stale.tsx",
                "const view: unknown = <div>{1}</div>;\nmodule.exports = 'AAAA';\n");
        NekoPreparedModule beforeContent = cache.prepare(tsx);
        Files.writeString(tsx, "const view: unknown = <div>{1}</div>;\nmodule.exports = 'BBBB';\n");
        NekoPreparedModule afterContent = cache.prepare(tsx);
        assertTrue(afterContent.code().contains("BBBB"), afterContent.code());
        assertNotEquals(beforeContent.cacheKey(), afterContent.cacheKey(), "tsx content change must invalidate");

        Path ts = write("prepare/stale.ts", "const value: number = 1;\nmodule.exports = value;\n");
        NekoPreparedModule beforeLanguage = cache.prepare(ts);
        assertEquals("typescript", beforeLanguage.languageId());
        compilers.registerLanguage("typescript-replacement", Set.of(".ts"),
                prefixingCompiler(".ts", "// replacement\n"));
        NekoPreparedModule afterLanguage = cache.prepare(ts);
        assertEquals("typescript-replacement", afterLanguage.languageId());
        assertNotEquals(beforeLanguage.cacheKey(), afterLanguage.cacheKey(),
                "ts language identity change must invalidate the prepared entry");

        Path mode = write("prepare/mode.ts", "export const value: number = 1;\n");
        NekoPreparedModule esm = cache.prepare(mode);
        assertEquals(NekoModuleMode.ESM, esm.mode());
        Files.writeString(mode, "module.exports = { value: 1 };\n");
        NekoPreparedModule cjs = cache.prepare(mode);
        assertEquals(NekoModuleMode.COMMONJS, cjs.mode());
        assertNotEquals(esm.cacheKey(), cjs.cacheKey(), "ts mode change must invalidate the prepared entry");

        Path jsx = write("prepare/mode.jsx", "module.exports = <p>jsx</p>;\n");
        NekoPreparedModule beforeJsxLanguage = cache.prepare(jsx);
        assertEquals("jsx", beforeJsxLanguage.languageId());
        compilers.registerLanguage("jsx-replacement", Set.of(".jsx"),
                prefixingCompiler(".jsx", "// jsx-replacement\n"));
        NekoPreparedModule afterJsxLanguage = cache.prepare(jsx);
        assertEquals("jsx-replacement", afterJsxLanguage.languageId());
        assertNotEquals(beforeJsxLanguage.cacheKey(), afterJsxLanguage.cacheKey(),
                "jsx language identity change must invalidate the prepared entry");
    }

    @Test
    void cjsOnlyModeTranspilesTsJsxTsxWithoutInvokingEsmParser() throws Exception {
        SandboxConfig cjsOnly = new SandboxConfig(false, false, false, false, false, true, false, false);
        NekoModulePipeline cjsPipeline = new NekoModulePipeline(compilers, cjsOnly);

        String tsSource = "const dep = require('./dep.ts');\nconst count: number = 42;\nmodule.exports = { dep, count };\n";
        NekoPreparedModule ts = cjsPipeline.prepare(write("prepare/cjs-only.ts", tsSource), tsSource);
        assertEquals("typescript", ts.languageId());
        assertEquals(NekoModuleMode.COMMONJS, ts.mode());
        assertNull(ts.esmAst(), "CJS-only .ts must not parse an ESM AST");
        assertNotNull(ts.cjsRecord(), "CJS-only .ts must run CJS static analysis");
        assertTrue(ts.cjsRecord().staticDependencies().contains("./dep.ts"), ts.cjsRecord().toString());
        assertFalse(ts.code().contains(": number"), ts.code());
        assertUsableMap(ts, tsSource);

        String jsxSource = "const dep = require('./dep.jsx');\nmodule.exports = <div id=\"cjs\">{dep}</div>;\n";
        NekoPreparedModule jsx = cjsPipeline.prepare(write("prepare/cjs-only.jsx", jsxSource), jsxSource);
        assertEquals("jsx", jsx.languageId());
        assertEquals(NekoModuleMode.COMMONJS, jsx.mode());
        assertNull(jsx.esmAst(), "CJS-only .jsx must not parse an ESM AST");
        assertNotNull(jsx.cjsRecord(), "CJS-only .jsx must run CJS static analysis");
        assertTrue(jsx.cjsRecord().staticDependencies().contains("./dep.jsx"), jsx.cjsRecord().toString());
        assertTrue(jsx.code().contains("__nekoJsxFactory('div'"), jsx.code());
        assertUsableMap(jsx, jsxSource);

        String tsxSource = "const dep = require('./dep.tsx');\nconst id: string = 'cjs';\nmodule.exports = <div id={id}>{dep}</div>;\n";
        NekoPreparedModule tsx = cjsPipeline.prepare(write("prepare/cjs-only.tsx", tsxSource), tsxSource);
        assertEquals("tsx", tsx.languageId());
        assertEquals(NekoModuleMode.COMMONJS, tsx.mode());
        assertNull(tsx.esmAst(), "CJS-only .tsx must not parse an ESM AST");
        assertNotNull(tsx.cjsRecord(), "CJS-only .tsx must run CJS static analysis");
        assertTrue(tsx.cjsRecord().staticDependencies().contains("./dep.tsx"), tsx.cjsRecord().toString());
        assertFalse(tsx.code().contains(": string"), tsx.code());
        assertTrue(tsx.code().contains("__nekoJsxFactory('div'"), tsx.code());
        assertUsableMap(tsx, tsxSource);

        // Malformed ESM import syntax that NekoEsmParser rejects must be skipped in CJS-only mode.
        String esmInvalidTs = "import * from './broken';\nconst v: number = 1;\n";
        Path esmInvalidFile = write("prepare/cjs-skip-esm.ts", esmInvalidTs);
        NekoPreparedModule skippedEsm = cjsPipeline.prepare(esmInvalidFile, esmInvalidTs);
        assertEquals(NekoModuleMode.COMMONJS, skippedEsm.mode());
        assertNull(skippedEsm.esmAst());

        NekoModulePipeline esmPipeline = new NekoModulePipeline(compilers, SandboxConfig.defaultConfig());
        assertThrows(Exception.class, () -> esmPipeline.prepare(esmInvalidFile, esmInvalidTs),
                "ESM mode must invoke NekoEsmParser and reject malformed import syntax");
    }

    private static IScriptCompiler prefixingCompiler(String extension, String prefix) {
        return new IScriptCompiler() {
            @Override
            public boolean canCompile(String candidate) {
                return extension.equalsIgnoreCase(candidate);
            }

            @Override
            public String compile(Path file, String sourceCode) {
                return prefix + sourceCode;
            }
        };
    }

    private static String hitSource(String name) {
        if (name.endsWith(".tsx")) {
            return "const view: unknown = <div>{1}</div>;\nmodule.exports = view;\n";
        }
        if (name.endsWith(".jsx")) {
            return "const view = <div>{1}</div>;\nmodule.exports = view;\n";
        }
        return "const value: number = 1;\nmodule.exports = value;\n";
    }

    /** Source map must be non-empty and map every generated line onto a real authored line. */
    private void assertUsableMap(NekoPreparedModule prepared, String authoredSource) {
        assertNotNull(prepared.sourceMap(), "every prepared TS/JSX/TSX module must publish a source map");
        JsonObject root = JsonParser.parseString(prepared.sourceMap()).getAsJsonObject();
        assertEquals(3, root.get("version").getAsInt());
        assertFalse(root.get("mappings").getAsString().isBlank(), "source map must carry mappings");

        SourceMapRegistry registry = new SourceMapRegistry(paths.root());
        registry.register(prepared.sourcePath(), prepared.sourceMap());
        int authoredLines = authoredSource.split("\\n", -1).length;
        int generatedLines = prepared.code().split("\\n", -1).length;
        for (int generatedLine = 1; generatedLine <= generatedLines; generatedLine++) {
            SourceMapRegistry.OriginalPosition mapped = registry.getMappedPosition(
                    prepared.sourcePath(), generatedLine, 1);
            assertTrue(mapped.line >= 1 && mapped.line <= authoredLines,
                    "generated line " + generatedLine + " must map into authored lines, was " + mapped);
        }
    }

    private static NekoJSPaths pathsFor(Path gameDir) throws Exception {
        Constructor<NekoJSPaths> constructor = NekoJSPaths.class.getDeclaredConstructor(Path.class);
        constructor.setAccessible(true);
        return constructor.newInstance(gameDir);
    }
}
