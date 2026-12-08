package com.tkisor.nekojs.core.module;

import com.tkisor.nekojs.api.compiler.FrontendSemantics;
import com.tkisor.nekojs.api.compiler.IScriptCompiler;
import com.tkisor.nekojs.api.event.ScriptBindingSchema;
import com.tkisor.nekojs.core.compiler.NekoBuiltinCompilers;
import com.tkisor.nekojs.core.compiler.NekoScriptLanguage;
import com.tkisor.nekojs.core.compiler.ScriptCompilerRegistry;
import com.tkisor.nekojs.core.compiler.python.PythonToJsCompiler;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
                ScriptCompilerRegistry registry = ScriptCompilerRegistry.createRuntimeRegistry();
                registry.registerLanguage("javascript", Set.of(extension), new IScriptCompiler() {
                    @Override public boolean canCompile(String ext) { return extension.equals(ext); }
                    @Override public String compile(Path file, String source) { return output; }
                });
                List<ScriptBindingSchema.Diagnostic> diagnostics = prepare(registry,
                        "frontend-override" + extension, "def declare_machines():\n    pass\n");
                assertTrue(diagnostics.stream().noneMatch(d -> message(d).contains("declare_machines")),
                        diagnostics.toString());
                if (output.contains("missing")) {
                    assertTrue(diagnostics.stream().anyMatch(d -> message(d).contains("missing")),
                            "Generated JS typos must still be checked");
                } else {
                    assertTrue(diagnostics.isEmpty(), diagnostics.toString());
                }
            }
        }
    }

    @Test
    void nativeJavaScriptStillReportsRealBindingTypos() throws Exception {
        ScriptCompilerRegistry registry = ScriptCompilerRegistry.createRuntimeRegistry();
        assertTrue(prepare(registry, "native.js", "Fixture.valid();").isEmpty());
        assertFalse(prepare(registry, "native.js", "Fixture.missing();").isEmpty());
    }

    @Test
    void unnamedBuiltinJavaScriptLanguagePreparesWithSourcePreflightEnabled() throws Exception {
        ScriptCompilerRegistry languageRegistry = ScriptCompilerRegistry.createRuntimeRegistry();
        languageRegistry.register(NekoBuiltinCompilers.JAVASCRIPT_LANGUAGE);
        assertTrue(prepare(languageRegistry, "unnamed-language.js", "Fixture.valid();").isEmpty());
        assertTrue(prepare(languageRegistry, "unnamed-language.js", "Fixture.missing();").stream()
                .anyMatch(d -> message(d).contains("missing")));

        ScriptCompilerRegistry compilerRegistry = ScriptCompilerRegistry.createRuntimeRegistry();
        compilerRegistry.register(NekoBuiltinCompilers.JAVASCRIPT);
        assertTrue(prepare(compilerRegistry, "unnamed-compiler.js", "Fixture.valid();").isEmpty());
        assertTrue(prepare(compilerRegistry, "unnamed-compiler.js", "Fixture.missing();").stream()
                .anyMatch(d -> message(d).contains("missing")));
    }

    @Test
    void namedJavaScriptPassthroughRespectsDeclaredNonJavaScriptSourceSemantics() throws Exception {
        var customSource = new FrontendSemantics.Input(FrontendSemantics.SOURCE_TEXT, "vendor:custom");
        var customOutput = new FrontendSemantics.Input(FrontendSemantics.GENERATED_TEXT, "vendor:custom");

        ScriptCompilerRegistry outputCompatible = ScriptCompilerRegistry.createRuntimeRegistry();
        outputCompatible.registerFrontend("vendor:custom-to-js", "1",
                new NekoScriptLanguage("custom", Set.of(".custom"), NekoBuiltinCompilers.JAVASCRIPT),
                new FrontendSemantics(customSource, FrontendSemantics.JAVASCRIPT_OUTPUT, Set.of()));
        assertTrue(prepare(outputCompatible, "custom-js.custom", "Fixture.valid();").isEmpty());
        assertTrue(prepare(outputCompatible, "custom-js.custom", "Fixture.missing();").stream()
                .anyMatch(d -> message(d).contains("missing")));

        ScriptCompilerRegistry opaque = ScriptCompilerRegistry.createRuntimeRegistry();
        opaque.registerFrontend("vendor:opaque", "1",
                new NekoScriptLanguage("opaque", Set.of(".opaque"), NekoBuiltinCompilers.JAVASCRIPT),
                new FrontendSemantics(customSource, customOutput, Set.of()));
        assertTrue(prepare(opaque, "opaque.opaque", "Fixture.missing();").isEmpty());
    }

    @Test
    void pythonSourcePreparesWithoutJsPreflightMisfires() throws Exception {
        ScriptCompilerRegistry registry = ScriptCompilerRegistry.createRuntimeRegistry();
        registry.registerLanguage("python", Set.of(".py"), new PythonToJsCompiler());
        assertTrue(prepare(registry, "python.py", "# comment\ndef greet():\n    return 7\nFixture.valid()\ngreet()\n").isEmpty());
        assertTrue(prepare(registry, "python.py", "Fixture.missing()\n").stream()
                .anyMatch(d -> message(d).contains("missing")));
    }

    @Test
    void typescriptSourcePreparesWithoutJsPreflightMisfires() throws Exception {
        ScriptCompilerRegistry registry = ScriptCompilerRegistry.createRuntimeRegistry();
        registry.register(NekoBuiltinCompilers.TYPESCRIPT_LANGUAGE);
        assertTrue(prepare(registry, "typescript.ts", "interface Block { getName(): string }\n"
                + "const width: number = 3;\nFixture.valid();\n").isEmpty());
        assertTrue(prepare(registry, "typescript.ts", "const width: number = 3;\nFixture.missing();\n")
                .stream().anyMatch(d -> message(d).contains("missing")));
    }

    private static List<ScriptBindingSchema.Diagnostic> prepare(ScriptCompilerRegistry registry,
                                                               String name, String source) throws Exception {
        NekoModulePipeline pipeline = new NekoModulePipeline(registry, SandboxConfig.defaultConfig());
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
}
