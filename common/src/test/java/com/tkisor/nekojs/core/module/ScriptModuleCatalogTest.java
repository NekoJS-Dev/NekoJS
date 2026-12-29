package com.tkisor.nekojs.core.module;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.api.compiler.FrontendSemantics;
import com.tkisor.nekojs.api.compiler.IScriptCompiler;
import com.tkisor.nekojs.api.compiler.ScriptCompileResult;
import com.tkisor.nekojs.api.compiler.ScriptCompilerRegistrar;
import com.tkisor.nekojs.api.module.ModuleApi;
import com.tkisor.nekojs.api.module.ModuleType;
import com.tkisor.nekojs.api.module.ScriptModule;
import com.tkisor.nekojs.api.plugin.ScriptModuleRegistrar;
import com.tkisor.nekojs.core.plugin.NekoCommonBuiltinPlugin;
import com.tkisor.nekojs.core.plugin.NekoPluginBootstrap;
import com.tkisor.nekojs.core.plugin.ScriptCompilersPoint;
import com.tkisor.nekojs.core.plugin.ScriptModulesPoint;
import com.tkisor.nekojs.script.prop.ScriptPropertyRegistry;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class ScriptModuleCatalogTest {
    @BeforeAll
    static void platform() {
        TestPlatformInit.ensureInitialized();
    }

    @Test
    void contributionsResolveAfterEveryFrontendAndBeforeAnyCompilation() {
        var descriptions = new AtomicInteger();
        var registrar = new ScriptModuleRegistrar[1];
        var module = new NekoJSPlugin() {
            @Override
            public void registerScriptModules(ScriptModuleRegistrar registry) {
                registrar[0] = registry;
                registry.register(ScriptModule.builder("example:tools/answer").alias("answer")
                        .source("answer.ts", "fixture source").frontend("fixture:literal")
                        .api(new ModuleApi(List.of(new ModuleApi.Value("answer", ModuleType.Primitive.INT)), List.of()))
                        .build());
            }
        };
        var language = new NekoJSPlugin() {
            @Override
            public void registerScriptCompilers(ScriptCompilerRegistrar registrar) {
                registrar.registerFrontend("fixture:literal", "1", "fixture", Set.of(".ts"), new IScriptCompiler() {
                    @Override
                    public ScriptCompileResult compile(Path file, String source, CompileOptions options) {
                        throw new AssertionError("Publishing contracts must not compile or execute guest code");
                    }

                    @Override
                    public ModuleApi describe(Path file, String source, CompileOptions options) {
                        assertEquals("fixture source", source);
                        assertEquals(Path.of("answer.ts"), file);
                        assertEquals(CompileOptions.builtin(CompileOptions.Purpose.SCRIPT_MODULE), options);
                        descriptions.incrementAndGet();
                        return new ModuleApi(List.of(
                                new ModuleApi.Value("answer", ModuleType.Primitive.UNKNOWN),
                                new ModuleApi.Value("name", ModuleType.Primitive.STRING)), List.of());
                    }
                }, new FrontendSemantics(FrontendSemantics.JAVASCRIPT_SOURCE,
                        FrontendSemantics.JAVASCRIPT_OUTPUT, Set.of()));
            }
        };
        for (boolean first : List.of(true, false)) {
            var runtime = NekoPluginBootstrap.bootstrap(first
                    ? List.of(module, new NekoCommonBuiltinPlugin(), language)
                    : List.of(language, new NekoCommonBuiltinPlugin(), module), new ScriptPropertyRegistry.Impl());
            var catalog = runtime.moduleCatalog();
            assertSame(catalog, runtime.extensionProduct(ScriptModulesPoint.ID, ScriptModuleCatalog.class));
            assertSame(catalog.module("answer"), catalog.module("example:tools/answer"));
            assertEquals("nekojs:typescript", catalog.module("path").capture().frontend().id());
            var contract = runtime.scriptModules().stream().filter(item -> item.id().equals("example:tools/answer"))
                    .findFirst().orElseThrow();
            assertEquals("fixture:literal", contract.frontend());
            assertEquals(ModuleType.Primitive.INT, catalog.index().find("answer", "answer").orElseThrow());
            assertTrue(catalog.index().find("nekojs:internal/define", "answer").isEmpty());
            assertEquals(List.of("example:tools/answer", "answer"), contract.specifiers());
            assertEquals(List.of(new ModuleApi.Value("answer", ModuleType.Primitive.INT),
                    new ModuleApi.Value("name", ModuleType.Primitive.STRING)), contract.api().values());
            assertFalse(catalog.specifiers().contains("nekojs:internal/define"));
            assertFalse(catalog.specifiers().contains("nekojs:internal/error-dashboard"));
            assertThrows(UnsupportedOperationException.class, () -> runtime.scriptModules().clear());
            assertThrows(UnsupportedOperationException.class, () -> catalog.specifiers().clear());
            assertThrows(IllegalStateException.class, () -> registrar[0].register(module("fixture:late").build()));
        }
        assertEquals(2, descriptions.get(), "Each root must describe a module exactly once, regardless of aliases");
    }

    @Test
    void rejectsDuplicateRoutesWithBothOwnersAndWithoutPartiallyAddingOtherAliases() {
        var catalog = new ScriptModuleCatalog.Builder(ScriptCompilersPoint.bundled());
        catalog.scopedTo("first-mod").register(module("example:one").alias("shared").build());
        var other = catalog.scopedTo("other-mod");
        var failure = assertThrows(IllegalArgumentException.class, () ->
                other.register(module("example:two").alias("safe").alias("shared").build()));
        assertTrue(failure.getMessage().contains("shared"));
        assertTrue(failure.getMessage().contains("first-mod"));
        assertTrue(failure.getMessage().contains("other-mod"));
        other.register(module("example:two").alias("safe").build());
        assertEquals(2, catalog.freeze().contracts().size());
    }

    @Test
    void checksFrontendIdsBeforeExecutionAndRequiresAnExecutableTarget() {
        for (String id : List.of("missing:js", "nekojs:typescript")) {
            var failure = reject(module("third:language").frontend(id).build());
            assertTrue(failure.contains("NEKO-1027"), failure);
            assertTrue(failure.contains(id), failure);
            assertTrue(failure.contains("nekojs:javascript"), failure);
        }
        var unsupported = new ScriptModuleCatalog.Builder(ScriptCompilersPoint.bundled());
        unsupported.scopedTo("third").register(ScriptModule.builder("third:unknown").source("file.unregistered", "").build());
        assertTrue(assertThrows(IllegalArgumentException.class, unsupported::freeze).getMessage().contains("unregistered"));
    }

    @Test
    void rejectsAFrontendWhoseOutputCannotRunInTheJavascriptHost() {
        var compilers = ScriptCompilersPoint.createBundledRegistry();
        compilers.registerFrontend("fixture:foreign", "1", "foreign", Set.of(".js"),
                (file, source, options) -> ScriptCompileResult.codeOnly(source),
                new FrontendSemantics(FrontendSemantics.JAVASCRIPT_SOURCE,
                        new FrontendSemantics.Input(FrontendSemantics.GENERATED_TEXT, "fixture:foreign"), Set.of()));
        compilers.freeze();
        var catalog = new ScriptModuleCatalog.Builder(compilers);
        catalog.scopedTo("foreign").register(module("example:foreign").frontend("fixture:foreign").build());
        var failure = assertThrows(IllegalArgumentException.class, catalog::freeze);
        assertTrue(failure.getMessage().contains("example:foreign"));
        assertTrue(failure.getMessage().contains("JavaScript"));
    }

    @Test
    void checksDependencyAliasesCyclesAndPrivateResources() {
        assertTrue(reject(module("test:a").requires("absent").build()).contains("absent"));
        assertTrue(reject(module("test:a").alias("aa").requires("test:b").build(),
                module("test:b").requires("aa").build()).contains("test:a -> test:b -> test:a"));
        assertTrue(reject(module("test:a").requires("test:private").build(),
                module("test:private").format(ScriptModule.Format.RESOURCE).build()).contains("test:private"));
        var builder = new ScriptModuleCatalog.Builder(ScriptCompilersPoint.bundled());
        var registrar = builder.scopedTo("test");
        registrar.register(module("test:a").requires("alias").build());
        registrar.register(module("test:b").alias("alias").build());
        registrar.register(module("test:c").format(ScriptModule.Format.BOOTSTRAP).requires("test:d").build());
        registrar.register(module("test:d").build());
        var ids = builder.freeze().installationOrder().stream().map(binding -> binding.module().id()).toList();
        assertEquals(List.of("test:d", "test:c", "test:b", "test:a"), ids);
    }

    private static String reject(ScriptModule... modules) {
        var builder = new ScriptModuleCatalog.Builder(ScriptCompilersPoint.bundled());
        var registrar = builder.scopedTo("test");
        for (var module : modules) registrar.register(module);
        var message = assertThrows(IllegalArgumentException.class, builder::freeze).getMessage();
        assertTrue(message.contains("NEKO-1037"), message);
        return message;
    }

    private static ScriptModule.Builder module(String id) {
        return ScriptModule.builder(id).source("module.js", "export const value = 1;");
    }
}
