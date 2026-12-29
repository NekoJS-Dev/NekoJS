package com.tkisor.nekojs.core.compiler;

import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.error.SourceMapRegistry;
import com.tkisor.nekojs.core.module.NekoEsmVirtualModuleRegistry;
import com.tkisor.nekojs.core.module.NekoModulePipeline;
import com.tkisor.nekojs.core.module.NekoModulePipelineCache;
import com.tkisor.nekojs.core.module.NekoPreparedModule;
import com.tkisor.nekojs.core.module.NekoTrustContext;
import com.tkisor.nekojs.core.plugin.NekoCommonBuiltinPlugin;
import com.tkisor.nekojs.core.plugin.ScriptCompilersPoint;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NekoCompilationPipelineJsxRuntimeTest {

    @Test
    void sharedJsxLanguagesUseTheRuntimeRequestedForEachCompilation() throws Exception {
        var jsx = ScriptCompilersPoint.bundled().capture(".jsx").compiler();
        var tsx = ScriptCompilersPoint.bundled().capture(".tsx").compiler();

        String classicBefore = jsx.compile(
                Path.of("classic-before.jsx"), "const node = <div/>", CompileOptions.DEFAULT).code();
        String automaticTsx = tsx.compile(
                Path.of("automatic.tsx"), "const node: unknown = <div/>", CompileOptions.AUTOMATIC_JSX).code();
        String classicAfter = jsx.compile(
                Path.of("classic-after.jsx"), "const node = <div/>", CompileOptions.DEFAULT).code();

        assertClassic(classicBefore);
        assertAutomatic(automaticTsx);
        assertClassic(classicAfter);
    }

    @Test
    void modulePipelineForwardsJsxAutomaticRuntimeSettingPerConfig(@TempDir Path root) throws Exception {
        TestPlatformInit.ensureInitialized(root);
        ScriptCompilerRegistry registry = ScriptCompilerRegistry.createRuntimeRegistry();
        new NekoCommonBuiltinPlugin().registerScriptCompilers(registry);
        registry.freeze();

        Path classicFile = root.resolve("classic.jsx");
        Path automaticFile = root.resolve("automatic.tsx");
        Files.writeString(classicFile, "const node = <div/>;\nmodule.exports = node;\n");
        Files.writeString(automaticFile, "const node: unknown = <div/>;\nexport default node;\n");

        SandboxConfig classicConfig = SandboxConfig.defaultConfig();
        SandboxConfig automaticConfig = new SandboxConfig(false, false, false, false, true, true, true, true);

        try (NekoModulePipelineCache classicCache = new NekoModulePipelineCache(
                new NekoModulePipeline(registry, classicConfig),
                new SourceMapRegistry(root), new NekoEsmVirtualModuleRegistry(root), NekoTrustContext.local());
             NekoModulePipelineCache automaticCache = new NekoModulePipelineCache(
                     new NekoModulePipeline(registry, automaticConfig),
                     new SourceMapRegistry(root), new NekoEsmVirtualModuleRegistry(root), NekoTrustContext.local())) {
            NekoPreparedModule classic = classicCache.prepare(classicFile);
            NekoPreparedModule automatic = automaticCache.prepare(automaticFile);

            assertClassic(classic.code());
            assertAutomatic(automatic.code());
        }
    }

    private static void assertClassic(String output) {
        assertTrue(output.contains("globalThis.__nekoJsxFactory("), "expected classic JSX output: " + output);
        assertFalse(output.contains("from 'nekojs/jsx-runtime'"), "classic output must not import the automatic runtime: " + output);
    }

    private static void assertAutomatic(String output) {
        assertTrue(output.contains("from 'nekojs/jsx-runtime'"), "expected automatic JSX runtime import: " + output);
        assertTrue(output.contains("jsx("), "expected automatic JSX call: " + output);
        assertFalse(output.contains("globalThis.__nekoJsxFactory("), "automatic output must not use the classic factory: " + output);
    }
}
