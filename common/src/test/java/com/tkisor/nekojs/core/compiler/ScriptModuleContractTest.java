package com.tkisor.nekojs.core.compiler;

import com.google.gson.JsonPrimitive;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.catalog.ManualDeclarationCatalogEntry;
import com.tkisor.nekojs.api.catalog.TypeDocCatalogEntry;
import com.tkisor.nekojs.api.catalog.TypeDocsRegister;
import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.api.module.ModuleApi;
import com.tkisor.nekojs.api.module.ModuleContract;
import com.tkisor.nekojs.api.module.ScriptModule;
import com.tkisor.nekojs.core.compiler.ecma.EcmaDialect;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.error.DefaultErrorTracker;
import com.tkisor.nekojs.core.error.SourceMapRegistry;
import com.tkisor.nekojs.core.fs.NekoJSFileSystem;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.fs.SandboxPolicy;
import com.tkisor.nekojs.core.module.NekoEsmVirtualModuleRegistry;
import com.tkisor.nekojs.core.module.NekoModulePipeline;
import com.tkisor.nekojs.core.module.NekoModulePipelineCache;
import com.tkisor.nekojs.core.module.NekoTrustContext;
import com.tkisor.nekojs.core.node.NekoNodeModuleInstaller;
import com.tkisor.nekojs.core.plugin.NekoCommonBuiltinPlugin;
import com.tkisor.nekojs.core.plugin.ScriptCompilersPoint;
import com.tkisor.nekojs.core.plugin.ScriptModulesPoint;
import com.tkisor.nekojs.probe.backend.typescript.TypeScriptModuleDeclarations;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import graal.graalvm.polyglot.Context;
import graal.graalvm.polyglot.io.IOAccess;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/// Verify real GraalJS exports against the public catalog and TypeScript's view of every alias.
class ScriptModuleContractTest {
    @BeforeAll
    static void initialize() {
        TestPlatformInit.ensureInitialized();
    }

    @Test
    void typeDocsOnlyProvideHostGlobals() {
        var declarations = new LinkedHashMap<String, String>();
        new NekoCommonBuiltinPlugin().registerTypeDocs(new TypeDocsRegister() {
            @Override public void register(TypeDocCatalogEntry entry) {}
            @Override public void registerManualDeclaration(ManualDeclarationCatalogEntry entry) {
                assertNull(declarations.put(entry.id(), entry.declaration()), entry.id());
            }
        });
        String all = String.join("\n", declarations.values());
        assertTrue(all.contains("interface Console {"), all);
        assertTrue(all.contains("declare function require("), all);
        assertFalse(all.contains("declare module 'node:"), all);
        try (var context = Context.create("js")) {
            assertTrue(context.eval("js", "['log','info','debug','dir','error','warn','assert','clear',"
                    + "'count','countReset','group','groupCollapsed','groupEnd','time','timeEnd','timeLog']"
                    + ".every(name => typeof console[name] === 'function')").asBoolean());
        }
    }

    @Test
    void inlineTypeScriptIifeModuleIsErasedToRunnableJs() {
        String src = """
                ;(function () {
                  interface SampleInfo { id: number; name: string }
                  type Status = 'ok' | 'error'
                  function getInfo(id: number): SampleInfo { return { id, name: 'item-' + id } }
                  function status(): Status { return 'ok' }
                  const version: string = '1.0.0'
                  module.exports = { getInfo, status, version }
                })()
                """;
        String js = EcmaDialect.TYPESCRIPT.compile(Path.of("sample.ts"), src, CompileOptions.DEFAULT).code();
        assertFalse(js.contains("interface SampleInfo"), js);
        assertFalse(js.contains("type Status"), js);
        assertFalse(js.contains(": number"), js);
        assertFalse(js.contains(": string"), js);
        try (var context = Context.create("js")) {
            var exports = context.eval("js", "const module = {};\n" + js + "\nmodule.exports");
            assertEquals("item-4", exports.invokeMember("getInfo", 4).getMember("name").asString());
            assertEquals("ok", exports.invokeMember("status").asString());
        }
    }

    @Test
    void runtimeAndDeclarationExportsMatchEveryRegisteredSpecifier() throws IOException {
        var paths = NekoJSPaths.get();
        var config = SandboxConfig.defaultConfig();
        var compilers = ScriptCompilersPoint.bundled();
        var catalog = ScriptModulesPoint.bundled();
        var consumer = new StringBuilder("""
                // Generated from the live module table, independent of declaration rendering.
                type Equal<A, B> = [A, B] extends [B, A] ? true : false;
                type Verify<T extends true> = T;
                """);
        try (var cache = new NekoModulePipelineCache(new NekoModulePipeline(compilers, config),
                new SourceMapRegistry(paths.root()), new NekoEsmVirtualModuleRegistry(paths.root()), NekoTrustContext.local());
             var context = Context.newBuilder("js").allowAllAccess(true)
                     .allowIO(IOAccess.newBuilder().fileSystem(new NekoJSFileSystem(paths.root(),
                             new SandboxPolicy(config, paths), paths, cache)).build()).build();
             var runtime = NekoNodeModuleInstaller.install(context, ScriptType.TEST, paths,
                     new DefaultErrorTracker(paths, config), config, cache)) {
            var table = context.eval("js", "globalThis.__nekoScriptModules");
            assertEquals(catalog.specifiers(), table.getMemberKeys());
            assertFalse(table.hasMember("node:example"));
            var keys = context.eval("js", "id => Object.keys(globalThis.__nekoScriptModules[id])");
            int check = 0;
            for (var module : catalog.contracts()) {
                var declared = module.api().values().stream().map(ModuleApi.Value::name).collect(Collectors.toCollection(TreeSet::new));
                assertFalse(declared.isEmpty(), module.id());
                if (module.format() == ScriptModule.Format.COMMON_JS) declared.add("default");
                for (String id : module.specifiers()) {
                    var runtimeKeys = keys.execute(id);
                    var exported = new TreeSet<String>();
                    for (long i = 0; i < runtimeKeys.getArraySize(); i++) exported.add(runtimeKeys.getArrayElement(i).asString());
                    if (module.format() == ScriptModule.Format.COMMON_JS) exported.add("default");
                    assertEquals(declared, exported, id);
                    String literals = exported.stream().map(name -> new JsonPrimitive(name).toString()).collect(Collectors.joining(" | "));
                    consumer.append("type Check").append(check++).append(" = Verify<Equal<keyof typeof import('")
                            .append(id).append("'), ").append(literals).append(">>;\n");
                }
            }
            verifyAssertAliases(context);
        }

        Path output = Files.createDirectories(Path.of("build/probe-ts-modules"));
        Files.writeString(output.resolve("runtime-exports.ts"), consumer);
        Files.writeString(output.resolve("modules.d.ts"), TypeScriptModuleDeclarations.render(catalog.contracts()));
        // The source project already includes each module's own declare global block.
        // Keep the ambient imports and require overloads without redeclaring those globals.
        var dependencies = catalog.contracts().stream().map(ScriptModuleContractTest::dependencyContract).toList();
        Files.writeString(output.resolve("source-dependencies.d.ts"), TypeScriptModuleDeclarations.render(dependencies));
    }

    private static ModuleContract dependencyContract(ModuleContract module) {
        ModuleApi api = module.api();
        if (api.augmentations().isEmpty() || !module.filename().endsWith(".ts")) return module;
        var local = new ModuleApi(api.values(), api.types(), api.reexports(), api.typeImports());
        return new ModuleContract(module.id(), module.aliases(), module.filename(), module.frontend(),
                module.format(), local, module.declarations());
    }

    private static void verifyAssertAliases(Context context) {
        assertTrue(context.eval("js", """
                ((require) => {
                  const check = require('node:assert');
                  check(true);
                  check.default(true);
                  return ['assert','node:assert','assert/strict','node:assert/strict']
                    .every(id => typeof require(id) === 'function' && require(id).default === require(id))
                    && check.deepEqual({x:1}, {x:1}) && !check.deepEqual({x:1}, {x:2})
                    && [[], [1], [1,2], [1,2,'message'], [1,2,'message','operator']].every(args => {
                        try { check.fail(...args); return false; }
                        catch (error) { return error instanceof check.AssertionError; }
                    });
                })(globalThis.__nekoScriptRequire)
                """).asBoolean());
    }
}
