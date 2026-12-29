package com.tkisor.nekojs.core.module;

import com.tkisor.nekojs.api.compiler.FrontendSemantics;
import com.tkisor.nekojs.api.compiler.ScriptCompileResult;
import com.tkisor.nekojs.api.event.ScriptBindingSchema;
import com.tkisor.nekojs.core.compiler.NekoScriptLanguage;
import com.tkisor.nekojs.core.compiler.ScriptCompilerRegistry;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.module.esm.NekoEsmLinkException;
import com.tkisor.nekojs.core.plugin.ScriptCompilersPoint;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// JS-only checks use authored native JS or the captured frontend's generated JavaScript.
class NekoModulePipelinePreflightGateTest {
    @BeforeAll
    static void bindPlatform() {
        TestPlatformInit.ensureInitialized();
    }

    @Test
    void overriddenJsFrontendChecksGeneratedCodeInsteadOfItsRawSyntax() throws Exception {
        for (String extension : List.of(".js", ".custom")) {
            for (String output : List.of("const value = 1;", "Fixture.missing();")) {
                ScriptCompilerRegistry registry = ScriptCompilersPoint.createBundledRegistry();
                var semantics = new FrontendSemantics(new FrontendSemantics.Input(
                        FrontendSemantics.SOURCE_TEXT, "vendor:raw"), FrontendSemantics.JAVASCRIPT_OUTPUT, Set.of());
                registry.registerFrontend("vendor:generated", "1", "javascript", Set.of(extension),
                        (file, source, options) -> ScriptCompileResult.codeOnly(output), semantics);
                var config = new SandboxConfig(false, false, false, false, true, true, false, true,
                        SandboxConfig.PACK_SYNC_OFF, false, false,
                        Map.of(extension, new SandboxConfig.LanguagePipeline("vendor:generated", null, null)));
                List<ScriptBindingSchema.Diagnostic> diagnostics = prepare(registry, config,
                        "frontend-override" + extension, "def declare_machines():\n    pass\n");
                assertTrue(diagnostics.stream().noneMatch(d -> message(d).contains("declare_machines")),
                        diagnostics.toString());
                if (output.contains("missing")) {
                    assertTrue(diagnostics.stream().anyMatch(d -> message(d).contains("missing")),
                            "Generated JS typos must still be checked");
                    assertTrue(diagnostics.stream().filter(d -> message(d).contains("missing"))
                            .allMatch(d -> d.throwable() instanceof NekoEsmLinkException failure
                                    && failure.diagnostic().line() == -1 && failure.diagnostic().column() == -1),
                            "Generated-only diagnostics must not claim an authored position");
                } else {
                    assertTrue(diagnostics.isEmpty(), diagnostics.toString());
                }
            }
        }
    }

    @Test
    void nativeJavaScriptStillReportsRealBindingTypos() throws Exception {
        ScriptCompilerRegistry registry = ScriptCompilersPoint.createBundledRegistry();
        assertTrue(prepare(registry, "native.js", "Fixture.valid();").isEmpty());
        assertFalse(prepare(registry, "native.js", "Fixture.missing();").isEmpty());
    }

    @Test
    void unnamedJavaScriptCompilersValidateTheirOutputs() throws Exception {
        var languageRegistry = ScriptCompilersPoint.createBundledRegistry();
        var js = ScriptCompilersPoint.bundled().capture(".js").compiler();
        languageRegistry.registerLanguage("javascript", Set.of(".unnamed"), js);
        assertTrue(prepare(languageRegistry, "unnamed-language.unnamed", "Fixture.valid();").isEmpty());
        assertTrue(prepare(languageRegistry, "unnamed-language.unnamed", "Fixture.missing();").stream()
                .anyMatch(d -> message(d).contains("missing")));

        var compilerRegistry = ScriptCompilersPoint.createBundledRegistry();
        compilerRegistry.register(".bare", js);
        assertTrue(prepare(compilerRegistry, "unnamed-compiler.bare", "Fixture.valid();").isEmpty());
        assertTrue(prepare(compilerRegistry, "unnamed-compiler.bare", "Fixture.missing();").stream()
                .anyMatch(d -> message(d).contains("missing")));
    }

    @Test
    void namedJavaScriptPassthroughRespectsDeclaredNonJavaScriptSourceSemantics() throws Exception {
        var customSource = new FrontendSemantics.Input(FrontendSemantics.SOURCE_TEXT, "vendor:custom");
        var customOutput = new FrontendSemantics.Input(FrontendSemantics.GENERATED_TEXT, "vendor:custom");

        ScriptCompilerRegistry outputCompatible = ScriptCompilersPoint.createBundledRegistry();
        outputCompatible.registerFrontend("vendor:custom-to-js", "1",
                new NekoScriptLanguage("custom", Set.of(".custom"), ScriptCompilersPoint.bundled().capture(".js").compiler()),
                new FrontendSemantics(customSource, FrontendSemantics.JAVASCRIPT_OUTPUT, Set.of()));
        assertTrue(prepare(outputCompatible, "custom-js.custom", "Fixture.valid();").isEmpty());
        assertTrue(prepare(outputCompatible, "custom-js.custom", "Fixture.missing();").stream()
                .anyMatch(d -> message(d).contains("missing")));

        ScriptCompilerRegistry opaque = ScriptCompilersPoint.createBundledRegistry();
        opaque.registerFrontend("vendor:opaque", "1",
                new NekoScriptLanguage("opaque", Set.of(".opaque"), ScriptCompilersPoint.bundled().capture(".js").compiler()),
                new FrontendSemantics(customSource, customOutput, Set.of()));
        assertTrue(prepare(opaque, "opaque.opaque", "Fixture.missing();").isEmpty());
    }

    @Test
    void pythonSourcePreparesWithoutJsPreflightMisfires() throws Exception {
        ScriptCompilerRegistry registry = ScriptCompilersPoint.createBundledRegistry();

        var valid = prepare(registry, "python.py", "# comment\ndef greet():\n    return 7\nFixture.valid()\ngreet()\n");
        assertTrue(valid.isEmpty(), valid.toString());
        assertTrue(prepare(registry, "python.py", "Fixture.missing()\n").stream()
                .anyMatch(d -> message(d).contains("missing")));
    }

    @Test
    void typescriptSourcePreparesWithoutJsPreflightMisfires() throws Exception {
        ScriptCompilerRegistry registry = ScriptCompilersPoint.createBundledRegistry();

        assertTrue(prepare(registry, "typescript.ts", "interface Block { getName(): string }\n"
                + "const width: number = 3;\nFixture.valid();\n").isEmpty());
        assertTrue(prepare(registry, "typescript.ts", "const width: number = 3;\nFixture.missing();\n")
                .stream().anyMatch(d -> message(d).contains("missing")));
    }

    private static List<ScriptBindingSchema.Diagnostic> prepare(ScriptCompilerRegistry registry,
                                                               String name, String source) throws Exception {
        return prepare(registry, SandboxConfig.defaultConfig(), name, source);
    }

    private static List<ScriptBindingSchema.Diagnostic> prepare(ScriptCompilerRegistry registry, SandboxConfig config,
                                                               String name, String source) throws Exception {
        NekoModulePipeline pipeline = new NekoModulePipeline(registry, config);
        Path file = Path.of("server_scripts", name).toAbsolutePath();
        var diagnostics = new ArrayList<ScriptBindingSchema.Diagnostic>();
        var view = new ScriptBindingSchema.View(
                Map.of("Fixture", new ScriptBindingSchema.BindingMembers(Set.of("valid"))),
                Set.of("console"), diagnostics::add);
        pipeline.prepareCaptured(file, source, NekoTrustApprovedSource.local(file), pipeline.captureBinding(file), view);
        return diagnostics;
    }

    private static String message(ScriptBindingSchema.Diagnostic diagnostic) {
        return diagnostic.throwable().getMessage();
    }

    @Test
    void pythonProtocolHelpersPreserveHostDiagnostics() throws Exception {
        var registry = ScriptCompilersPoint.createBundledRegistry();
        String source = """
                counter = 0
                def update():
                    global counter
                    counter += 1
                    yield counter
                async def consume(rows):
                    async for row in rows:
                        await row()
                keys = {(1,2), (2,3)}
                text = "{:03d}".format(pow(3,4,5))
                items = [ord('A'), ord('B')]
                items[:] = zip(items, keys, strict=True)
                matched = type(3) is int
                Fixture.valid()
                """;
        var diagnostics = prepare(registry, "protocols.py", source);
        assertTrue(diagnostics.isEmpty(), diagnostics.toString());
    }

    @Test
    void generatedPythonHelpersDoNotMaskInvalidHostCalls() throws Exception {
        var registry = ScriptCompilersPoint.createBundledRegistry();
        String source = """
                class Box:
                    def __init__(self, value=3): self.value = value
                    def render(self): return f'{self.value:.2f}'
                data = {1: Box(), '2': [1, 2]}
                try:
                    text = data[1].render()
                    values = sorted([v * 2 for v in data['2']])
                except (ValueError, TypeError): pass
                Fixture.valid()
                """;
        var valid = prepare(registry, "helpers.py", source);
        assertTrue(valid.isEmpty(), valid.toString());
        var invalid = prepare(registry, "helpers.py", source + "Fixture.missing()\nTypo.call()\n");
        assertEquals(2, invalid.size(), invalid.toString());
        assertTrue(invalid.stream().anyMatch(d -> message(d).contains("missing")));
        assertTrue(invalid.stream().anyMatch(d -> message(d).contains("Typo")));
    }

}
