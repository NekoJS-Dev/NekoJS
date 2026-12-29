package com.tkisor.nekojs.core.module;

import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.api.compiler.IScriptCompiler;
import com.tkisor.nekojs.api.compiler.ScriptCompileResult;
import com.tkisor.nekojs.core.ScriptFilePolicy;
import com.tkisor.nekojs.core.compiler.ScriptCompilerRegistry;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.error.SourceMapRegistry;
import com.tkisor.nekojs.core.fs.NekoJSFileSystem;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.fs.SandboxPolicy;
import com.tkisor.nekojs.core.plugin.ScriptCompilersPoint;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import graal.graalvm.polyglot.Context;
import graal.graalvm.polyglot.PolyglotException;
import graal.graalvm.polyglot.Value;
import graal.graalvm.polyglot.io.IOAccess;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.data.Binding;
import com.tkisor.nekojs.api.data.BindingExposure;
import com.tkisor.nekojs.api.data.ModuleBinding;
import com.tkisor.nekojs.api.module.ScriptModule;
import com.tkisor.nekojs.api.plugin.IPluginRuntime;
import com.tkisor.nekojs.core.api.ApiModuleInstaller;
import com.tkisor.nekojs.core.module.esm.NekoEsmLinkException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.concurrent.CompletionException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Module identity for CJS require/module.exports and ESM import/export/link keeps its behavior
 * across repeated loads, circular dependencies and calls from another entry. An execution error
 * raised across import points back to the original file and module identity.
 *
 * <p>Behavior is observed through the public entry points
 * {@link NekoScriptModuleLoaderHost#loadEntry}, {@code requireFrom} and {@code nativeImport}.
 */
class NekoModuleIdentityLifecycleTest {
    @TempDir
    Path gameDir;

    private NekoJSPaths paths;
    private Context context;
    private NekoScriptModuleLoaderHost host;
    private NekoModulePipelineCache cache;
    private ScriptCompilerRegistry compilers;

    @BeforeEach
    void setUp() throws Exception {
        TestPlatformInit.ensureInitialized();
        paths = NekoJSPaths.fromGameDir(gameDir);
        Files.createDirectories(paths.serverScripts().resolve("src"));
        compilers = ScriptCompilersPoint.createBundledRegistry();
        // Loader identity tests replace the user compiler while packaged module bindings stay fixed.
        var modules = new ScriptModuleCatalog.Builder(ScriptCompilersPoint.bundled());
        var registrar = modules.scopedTo("mymod");
        registrar.register(ScriptModule.builder("fixture:bootstrap")
                .resource(getClass(), "/nekojs/node/internal/define.js").format(ScriptModule.Format.BOOTSTRAP).build());
        registrar.register(ScriptModule.builder("fixture:loader")
                .resource(getClass(), "/nekojs/node/internal/script-loader.js").format(ScriptModule.Format.BOOTSTRAP)
                .requires("fixture:bootstrap").build());
        registrar.register(ScriptModule.builder("mymod:hello")
                .source("hello.cjs", "module.exports = { value: 42 };").format(ScriptModule.Format.COMMON_JS).build());

        cache = new NekoModulePipelineCache(new NekoModulePipeline(compilers, SandboxConfig.defaultConfig()),
                new SourceMapRegistry(paths.root()), new NekoEsmVirtualModuleRegistry(paths.root()),
                NekoTrustContext.local(), modules.freeze());
        // Production wiring: guest imports resolve virtual ESM modules through NekoJSFileSystem, the same
        // way NekoSandboxFactory does it.
        IOAccess ioAccess = IOAccess.newBuilder()
                .fileSystem(new NekoJSFileSystem(paths.root(),
                        new SandboxPolicy(SandboxConfig.defaultConfig(), paths), paths, cache))
                .build();
        context = Context.newBuilder("js").allowAllAccess(true).allowIO(ioAccess).build();
        host = new NekoScriptModuleLoaderHost(
                context, new NekoModuleResolver(paths.gameDir(), paths.root(), paths.nodeModules(),
                        new ScriptFilePolicy(compilers), cache.moduleCatalog()), cache);
        context.getBindings("js").putMember("__nekoScriptModuleLoaderHost", host);
        ScriptModuleInstaller.install(context, host, cache);
    }

    @AfterEach
    void tearDown() {
        try {
            host.close();
        } finally {
            context.close();
            cache.close();
        }
    }

    @Test
    void packageRoutesSelectDistinctTargetsAndReloadOnlyTheirImporters() throws Exception {
        Path dir = paths.serverScripts().resolve("src");
        Path pkg = Files.createDirectories(paths.nodeModules().resolve("tool.kit"));
        String esm = "server_scripts/src/entry.mjs";
        String cjs = "server_scripts/src/require.cjs";
        Files.writeString(dir.resolve("entry.mjs"), "import value from 'tool.kit'; export const answer = value.answer;");
        Files.writeString(dir.resolve("require.cjs"), "module.exports = require('tool.kit');");
        Files.writeString(pkg.resolve("index.js"), "module.exports = {answer: 9};");
        Path old = Files.writeString(pkg.resolve("import.mjs"), "export default {answer: 42};");
        Files.writeString(pkg.resolve("require.cjs"), "module.exports = {answer: 43};");
        Path manifest = Files.writeString(pkg.resolve("package.json"), """
                {"exports": {".": {"import": "./import.mjs", "require": "./require.cjs"}}}
                """);
        assertEquals(42, asValue(host.loadEntry(esm)).getMember("answer").asInt());
        assertEquals(43, asValue(host.loadEntry(cjs)).getMember("answer").asInt());
        assertEquals(Set.of(esm, cjs), Set.copyOf(host.affectedEntries(manifest.toString())));
        assertEquals(List.of(esm), host.affectedEntries(old.toString()));

        Files.writeString(manifest, """
                {"exports": {".": {"import": "./require.cjs", "require": "./index.js"}}}
                """);
        Files.delete(old);
        assertEquals(43, asValue(host.loadEntry(esm)).getMember("answer").asInt());
        assertEquals(9, asValue(host.loadEntry(cjs)).getMember("answer").asInt());

        Files.delete(manifest);
        assertEquals(Set.of(esm, cjs), Set.copyOf(host.affectedEntries(manifest.toString())));
        assertEquals(9, asValue(host.loadEntry(esm)).getMember("answer").asInt());
        Files.writeString(manifest, "{\"main\":\"./require.cjs\"}");
        assertEquals(43, asValue(host.loadEntry(esm)).getMember("answer").asInt());
        assertEquals(43, asValue(host.loadEntry(cjs)).getMember("answer").asInt());
    }

    @Test
    void projectPathsParticipateInStaticDynamicAndCommonJsReloads() throws Exception {
        Path dir = paths.serverScripts().resolve("src");
        Path first = Files.writeString(dir.resolve("first.cjs"), "module.exports = {answer: 21};");
        Files.writeString(dir.resolve("other.cjs"), "module.exports = {answer: 42};");
        String esm = "server_scripts/src/path.ts";
        String cjs = "server_scripts/src/path.cjs";
        String dynamic = "server_scripts/src/dynamic.mjs";
        Files.writeString(dir.resolve("path.ts"), "import data from '@lib'; export const answer = data.answer;");
        Files.writeString(dir.resolve("path.cjs"), "module.exports = require('@lib');");
        Files.writeString(dir.resolve("dynamic.mjs"), "export const answer = (await import('@lib')).default.answer;");
        Path config = Files.writeString(paths.serverScripts().resolve("tsconfig.json"), """
                {"compilerOptions": {"paths": {"@lib": ["./src/first.cjs"]}}}
                """);
        assertEquals(21, asValue(host.loadEntry(esm)).getMember("answer").asInt());
        assertEquals(21, asValue(host.loadEntry(cjs)).getMember("answer").asInt());
        assertEquals(21, asValue(host.loadEntryAsync(dynamic).get(10, TimeUnit.SECONDS)).getMember("answer").asInt());
        assertEquals(Set.of(esm, cjs, dynamic), Set.copyOf(host.affectedEntries(config.toString())));
        Files.writeString(config, """
                {"compilerOptions": {"paths": {"@lib": ["./src/other.cjs"]}}}
                """);
        assertEquals(42, asValue(host.loadEntry(cjs)).getMember("answer").asInt());
        assertEquals(42, asValue(host.loadEntry(esm)).getMember("answer").asInt());
        assertEquals(42, asValue(host.loadEntryAsync(dynamic).get(10, TimeUnit.SECONDS)).getMember("answer").asInt());
        assertTrue(host.affectedEntries(first.toString()).isEmpty());
    }

    @Test
    void metadataCannotBypassPackTrust() throws Exception {
        Path pkg = Files.createDirectories(paths.nodeModules().resolve("private"));
        Files.writeString(pkg.resolve("package.json"), "{\"exports\":\"./secret.js\"}");
        Files.writeString(pkg.resolve("secret.js"), "module.exports = 9;");
        Files.writeString(paths.root().resolve("tsconfig.json"), """
                {"compilerOptions":{"paths":{"private":["./other.js"]}}}
                """);
        try (var session = cache.openSession()) {
            session.restrictToPackRoot(paths.serverScripts());
            var resolver = new NekoModuleResolver(paths.gameDir(), paths.root(), paths.nodeModules(),
                    new ScriptFilePolicy(compilers), session.moduleCatalog());
            var restricted = new NekoScriptModuleLoaderHost(context, resolver, session);
            try {
                IOException error = assertThrows(IOException.class,
                        () -> restricted.resolveToString("server_scripts/src/pack.cjs", "private"));
                assertTrue(error.getMessage().contains("NEKO-1017"), error::getMessage);
                assertTrue(error.getMessage().contains("package.json"), error::getMessage);
            } finally {
                restricted.close();
            }
        }
    }

    @Test
    void autoDetectionTreatsReservedMemberNamesAsProperties() throws IOException {
        Path dir = paths.serverScripts().resolve("src");
        Files.writeString(dir.resolve("properties.js"), """
                const o = {};
                o.export = 9;
                o. /* comment */ import = () => o.export;
                function read() { return o['export'] }
                module.exports = [o.export, o?.import(), read()];
                """);
        Value result = asValue(host.loadEntry("./server_scripts/src/properties.js"));
        for (int i = 0; i < 3; i++) assertEquals(9, result.getArrayElement(i).asInt());
        Files.writeString(dir.resolve("genuine.js"), """
                import o from './properties.js';
                const obj = { import: () => o[1], export: o[0] };
                obj.import();
                export const number = obj.export;
                """);
        assertEquals(9, asValue(host.loadEntry("./server_scripts/src/genuine.js")).getMember("number").asInt());
    }

    @Test
    void everyJsLineTerminatorEndsALineCommentBeforeAnExport() throws IOException {
        int id = 0;
        for (String terminator : List.of("\n", "\r", "\r\n", "\u2028", "\u2029")) {
            String name = "after-comment-" + id++ + ".js";
            Files.writeString(paths.serverScripts().resolve("src").resolve(name),
                    "// export const value = 0" + terminator + "export const value = 42");
            assertEquals(42, asValue(host.loadEntry("./server_scripts/src/" + name)).getMember("value").asInt());
        }
    }

    @Test
    void commonJsReceiverStaysBoundToOriginalExports() throws IOException {
        Path dir = paths.serverScripts().resolve("src");
        Files.writeString(dir.resolve("child.cjs"), "this.initial = this === exports && this !== globalThis;");
        Files.writeString(dir.resolve("receiver.cjs"), """
                'use strict';
                const initial = exports;
                module.exports = { child: require('./child.cjs').initial };
                module.exports.same = this === initial && this !== module.exports;
                """);
        Value result = asValue(host.loadEntry("./server_scripts/src/receiver.cjs"));
        assertTrue(result.getMember("same").asBoolean());
        assertTrue(result.getMember("child").asBoolean());
    }

    @Test
    void esmRequireResolvesFromTheDeclaringModuleAndAllowsShadowing() throws IOException {
        Path dir = paths.serverScripts().resolve("src");
        Files.writeString(paths.root().resolve("where.cjs"), "module.exports = 'root';");
        Files.writeString(dir.resolve("where.cjs"), "module.exports = { tag: 'sibling' };");
        Files.writeString(dir.resolve("solo.cjs"), "module.exports = 42;");
        Files.writeString(dir.resolve("require.mjs"), """
                import sibling from './where.cjs';
                const required = require('./where.cjs');
                export const same = sibling === required && sibling.tag === 'sibling';
                export const resolved = require.resolve('./where.cjs');
                export const inner = (require => require('arg'))(x => 'local-' + x);
                export function later() { return require('./solo.cjs') }
                """);
        Value result = asValue(host.loadEntry("./server_scripts/src/require.mjs"));
        assertTrue(result.getMember("same").asBoolean());
        assertEquals("server_scripts/src/where.cjs", result.getMember("resolved").asString());
        assertEquals("local-arg", result.getMember("inner").asString());
        assertEquals(42, result.getMember("later").execute().asInt());
        Files.writeString(dir.resolve("local.mjs"), "const require = id => id; export const value = require('own');");
        assertEquals("own", asValue(host.loadEntry("./server_scripts/src/local.mjs")).getMember("value").asString());
    }

    @Test
    void esmRequireRespectsDeclarationAndExpressionScopes() throws IOException {
        Path dir = paths.serverScripts().resolve("src");
        Files.writeString(dir.resolve("comment.mjs"), "const /* local */ require = id => id; export const ok = require('own');");
        Files.writeString(dir.resolve("generator.mjs"), "function* require(){yield 1} export const ok = require().next().value;");
        Files.writeString(dir.resolve("scoped.mjs"), """
                const first = 1 +
                    2, /* local */ require = id => id;
                class C { static /* local */ { var require; } }
                const obj = { /* method */ run() { var require; } };
                export const ok = require(first);
                """);
        assertEquals("own", asValue(host.loadEntry("./server_scripts/src/comment.mjs")).getMember("ok").asString());
        assertEquals(1, asValue(host.loadEntry("./server_scripts/src/generator.mjs")).getMember("ok").asInt());
        assertEquals(3, asValue(host.loadEntry("./server_scripts/src/scoped.mjs")).getMember("ok").asInt());

        Files.writeString(paths.root().resolve("sibling.cjs"), "module.exports = 'root';");
        Files.writeString(dir.resolve("sibling.cjs"), "module.exports = 'sibling';");
        Files.writeString(dir.resolve("expression.mjs"), """
                const f = function require(){ return require };
                const C = class require { static self() { return require; } };
                export const ok = f() === f && C.self() === C && require('./sibling.cjs');
                """);
        Files.writeString(dir.resolve("loop.mjs"), """
                for (const require of []) {}
                for (let require = 0; require < 2; require++) {}
                export const ok = require('./sibling.cjs');
                """);
        assertEquals("sibling", asValue(host.loadEntry("./server_scripts/src/expression.mjs")).getMember("ok").asString());
        assertEquals("sibling", asValue(host.loadEntry("./server_scripts/src/loop.mjs")).getMember("ok").asString());
    }

    @Test
    void apiModulesShareCjsAndEsmNamespacesWithoutCreatingGlobals() throws Exception {
        var bindings = List.of(
                new ModuleBinding("nekojs", BindingExposure.Category.STABLE,
                        ScriptType.SERVER, Binding.of("answer", 42)),
                new ModuleBinding("addon", BindingExposure.Category.VERSION,
                        ScriptType.SERVER, Binding.of("answer", 7)));
        var runtime = (IPluginRuntime) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[]{IPluginRuntime.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "moduleBindings" -> bindings;
                    case "moduleEventGroups" -> List.of();
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        ApiModuleInstaller.install(context, runtime, ScriptType.SERVER);
        Path dir = paths.serverScripts().resolve("src");
        Files.writeString(dir.resolve("api.cjs"), "module.exports = require('nekojs/api/stable');");
        Files.writeString(dir.resolve("api.mjs"), "import * as api from 'nekojs/api/stable';\n"
                + "import { answer as addon } from 'nekojs/plugins/addon/api/version';\n"
                + "export const result = api.answer + addon;\n"
                + "export const same = api.default === globalThis.__nekoNodeResolve('nekojs/api/stable');");
        Value cjs = asValue(host.loadEntry("./server_scripts/src/api.cjs"));
        Value esm = asValue(host.loadEntry("./server_scripts/src/api.mjs"));
        assertEquals(42, cjs.getMember("answer").asInt());
        assertEquals(49, esm.getMember("result").asInt());
        assertTrue(esm.getMember("same").asBoolean());
        assertEquals("undefined", context.eval("js", "typeof answer").asString());
        assertTrue(context.eval("js", "Object.isFrozen(__nekoNodeResolve('nekojs/api/stable'))").asBoolean());
        assertThrows(PolyglotException.class, () -> context.eval("js",
                "Object.defineProperty(globalThis.__nekoScriptModules, 'nekojs/api/stable', { value: {} })"));
        Files.writeString(dir.resolve("missing-api.mjs"), "import { absent } from 'nekojs/api/stable'; export { absent };");
        assertThrows(IOException.class, () -> host.loadEntry("./server_scripts/src/missing-api.mjs"));
    }

    @Test
    void repeatedRequireReturnsIdenticalExports() throws Exception {
        Path dir = paths.serverScripts().resolve("src");
        Files.writeString(dir.resolve("id-dep.cjs"), "module.exports = { tag: 'dep' };\n");
        Files.writeString(dir.resolve("id-entry.cjs"),
                "const a = require('./id-dep.cjs');\n"
                        + "const b = require('./id-dep.cjs');\n"
                        + "module.exports = { same: a === b, tag: a.tag };\n");

        Value exports = asValue(host.loadEntry("./server_scripts/src/id-entry.cjs"));

        assertTrue(exports.getMember("same").asBoolean(), "重复 require 必须返回同一模块身份");
        assertEquals("dep", exports.getMember("tag").asString());
    }

    @Test
    void requireMissingBarePackageReportsModuleNotFoundBeforeSpecialExecution() throws Exception {
        Path entry = paths.serverScripts().resolve("src/missing-package-entry.cjs");
        Files.writeString(entry, "module.exports = require('missing-package');\n");

        IOException failure = assertThrows(IOException.class,
                () -> host.loadEntry("./server_scripts/src/missing-package-entry.cjs"));

        NekoModuleError staged = NekoModulePipelinePrepareTest.assertStaged(
                failure, NekoModuleError.Stage.RESOLVE, NekoModuleError.OWNER_RESOLUTION_CACHE);
        assertEquals("missing-package", staged.moduleId());
        assertTrue(staged.detail().contains("missing-package"));
        assertTrue(!staged.detail().contains("special"), "missing bare packages must not enter SPECIAL resolution");
    }

    @Test
    void requireRegisteredSpecialPluginModuleReturnsExports() throws Exception {
        Path entry = paths.serverScripts().resolve("src/registered-special-entry.cjs");
        Files.writeString(entry, "module.exports = require('mymod:hello');\n");
        Value exports = asValue(host.loadEntry("./server_scripts/src/registered-special-entry.cjs"));
        assertEquals(42, exports.getMember("value").asInt());
    }

    @Test
    void circularRequireTerminatesWithPartialExports() throws Exception {
        Path dir = paths.serverScripts().resolve("src");
        Files.writeString(dir.resolve("circ-a.cjs"),
                "exports.a = 1;\n"
                        + "const b = require('./circ-b.cjs');\n"
                        + "exports.bSeen = b.b;\n");
        Files.writeString(dir.resolve("circ-b.cjs"),
                "exports.b = 2;\n"
                        + "const a = require('./circ-a.cjs');\n"
                        + "exports.aSeen = a.a;\n");
        Files.writeString(dir.resolve("circ-entry.cjs"),
                "const a = require('./circ-a.cjs');\n"
                        + "const b = require('./circ-b.cjs');\n"
                        + "module.exports = { bSeen: a.bSeen, aSeen: b.aSeen };\n");

        // Node circular semantics: the module is put in the cache before it runs, so the module in the
        // cycle sees partial exports. This does not assert a StackOverflow.
        Value exports = asValue(host.loadEntry("./server_scripts/src/circ-entry.cjs"));

        assertEquals(2, exports.getMember("bSeen").asInt());
        assertEquals(1, exports.getMember("aSeen").asInt());
    }

    @Test
    void changedCjsSourceInvalidatesExportsWithoutExplicitInvalidate() throws Exception {
        Path entry = paths.serverScripts().resolve("src/stale-cjs.cjs");
        Files.writeString(entry, "module.exports = 'AAAA';\n");

        Value first = asValue(host.loadEntry("./server_scripts/src/stale-cjs.cjs"));
        assertEquals("AAAA", first.asString());

        Files.writeString(entry, "module.exports = 'BBBB';\n");

        Value second = asValue(host.loadEntry("./server_scripts/src/stale-cjs.cjs"));
        assertEquals("BBBB", second.asString(),
                "a changed prepared identity must not return the old CJS exports cache");
    }

    @Test
    void changedLanguageIdentityInvalidatesCjsExportsWithoutExplicitInvalidate() throws Exception {
        compilers.registerLanguage("javascript", Set.of(".identity"), compilers.capture(".js").compiler());
        Path entry = paths.serverScripts().resolve("src/language-identity.identity");
        Files.writeString(entry, "module.exports = 'native';\n");

        Value first = asValue(host.loadEntry("./server_scripts/src/language-identity.identity"));
        assertEquals("native", first.asString());

        compilers.registerLanguage("legacy-language-identity", Set.of(".identity"), new IScriptCompiler() {
            @Override
            public boolean canCompile(String extension) {
                return ".js".equalsIgnoreCase(extension);
            }

            @Override
            public ScriptCompileResult compile(Path file, String sourceCode, CompileOptions options) {
                return ScriptCompileResult.codeOnly("module.exports = 'legacy';\n");
            }
        });

        Value second = asValue(host.loadEntry("./server_scripts/src/language-identity.identity"));
        assertEquals("legacy", second.asString(),
                "a changed language identity must not return the old CJS exports cache");
    }

    @Test
    void changedEsmSourceInvalidatesNamespaceWithoutExplicitInvalidate() throws Exception {
        Path entry = paths.serverScripts().resolve("src/stale-esm.mjs");
        Files.writeString(entry, "export const value = 'AAAA';\n");

        Value first = asValue(host.loadEntry("./server_scripts/src/stale-esm.mjs"));
        assertEquals("AAAA", first.getMember("value").asString());

        Files.writeString(entry, "export const value = 'BBBB';\n");

        Value second = asValue(host.loadEntry("./server_scripts/src/stale-esm.mjs"));
        assertEquals("BBBB", second.getMember("value").asString(),
                "a changed prepared identity must not return the old ESM namespace");
    }

    @Test
    void changedStaticEsmChildInvalidatesParentWithoutExplicitInvalidate() throws Exception {
        Path dir = paths.serverScripts().resolve("src");
        Path child = dir.resolve("static-child.mjs");
        Path entry = dir.resolve("static-entry.mjs");
        Files.writeString(child, "export const value = 'AAAA';\n");
        Files.writeString(entry, "import { value } from './static-child.mjs';\nexport { value };\n");

        Value first = asValue(host.loadEntry("./server_scripts/src/static-entry.mjs"));
        assertEquals("AAAA", first.getMember("value").asString());

        Files.writeString(child, "export const value = 'BBBB';\n");

        Value second = asValue(host.loadEntry("./server_scripts/src/static-entry.mjs"));
        assertEquals("BBBB", second.getMember("value").asString(),
                "a changed static ESM child must invalidate the parent execution cache");
    }

    @Test
    void changedDynamicJsonChildInvalidatesParentAndRetainsDependencyPath() throws Exception {
        Path dir = paths.serverScripts().resolve("src");
        Path child = dir.resolve("dynamic-data.json");
        Path entry = dir.resolve("dynamic-json-entry.mjs");
        Files.writeString(child, "{\"value\":\"AAAA\"}\n");
        Files.writeString(entry, "const pending = await import('./dynamic-data.json');\n"
                + "export const value = (await pending).default.value;\n");

        Value first = asValue(host.loadEntryAsync("./server_scripts/src/dynamic-json-entry.mjs")
                .get(10, TimeUnit.SECONDS));
        assertEquals("AAAA", first.getMember("value").asString());
        assertTrue(host.affectedEntries("./server_scripts/src/dynamic-data.json")
                        .contains("server_scripts/src/dynamic-json-entry.mjs"),
                "dynamic JSON resolution must be retained in the dependency graph");

        Files.writeString(child, "{\"value\":\"BBBB\"}\n");

        Value second = asValue(host.loadEntryAsync("./server_scripts/src/dynamic-json-entry.mjs")
                .get(10, TimeUnit.SECONDS));
        assertEquals("BBBB", second.getMember("value").asString(),
                "a changed dynamic JSON child must invalidate the parent execution cache");
    }

    @Test
    void esmCycleUsesExistingLinkAndEvaluationSemantics() throws Exception {
        Path dir = paths.serverScripts().resolve("src");
        Files.writeString(dir.resolve("cycle-a.mjs"),
                "import { bValue } from './cycle-b.mjs';\n"
                        + "export function getA() { return 'a'; }\n"
                        + "export const fromB = bValue;\n");
        Files.writeString(dir.resolve("cycle-b.mjs"),
                "import { getA } from './cycle-a.mjs';\n"
                        + "export const bValue = 'b';\n"
                        + "export const fromA = getA();\n");

        Value namespace = asValue(host.loadEntry("./server_scripts/src/cycle-a.mjs"));

        assertEquals("b", namespace.getMember("fromB").asString());
    }

    @Test
    void literalDynamicImportResolvesAtRuntimeRecordsDependencyAndInvalidatesParent() throws Exception {
        Path dir = paths.serverScripts().resolve("src");
        Path child = dir.resolve("dynamic-child.mjs");
        Path entry = dir.resolve("dynamic-entry.mjs");
        Files.writeString(child, "export const value = 'AAAA';\n");
        Files.writeString(entry, "const pending = await import('./dynamic-child.mjs');\n"
                + "export const value = pending.value;\n");

        Value first = asValue(host.loadEntryAsync("./server_scripts/src/dynamic-entry.mjs")
                .get(10, TimeUnit.SECONDS));
        assertEquals("AAAA", first.getMember("value").asString());

        Files.writeString(child, "export const value = 'BBBB';\n");

        Value second = asValue(host.loadEntryAsync("./server_scripts/src/dynamic-entry.mjs")
                .get(10, TimeUnit.SECONDS));
        assertEquals("BBBB", second.getMember("value").asString(),
                "a changed dynamic child must invalidate the parent execution cache");
    }

    @Test
    void literalDynamicImportResolutionFailureKeepsResolveStageAndCause() throws Exception {
        Path entry = paths.serverScripts().resolve("src/dynamic-missing.mjs");
        Files.writeString(entry, "const pending = await import('./does-not-exist.mjs');\n"
                + "export { pending };\n");

        ExecutionException failure = assertThrows(ExecutionException.class,
                () -> host.loadEntryAsync("./server_scripts/src/dynamic-missing.mjs")
                        .get(10, TimeUnit.SECONDS));

        NekoModuleError staged = NekoModulePipelinePrepareTest.assertStaged(
                failure, NekoModuleError.Stage.RESOLVE, NekoModuleError.OWNER_RESOLUTION_CACHE);
        assertEquals("./does-not-exist.mjs", staged.moduleId());
        assertTrue(staged.sourcePath().replace('\\', '/').endsWith("dynamic-missing.mjs"), staged.detail());
        assertNotNull(staged.getCause(), "literal dynamic import must retain resolver I/O cause");
    }

    @Test
    void literalDynamicImportLinkFailureKeepsLinkStageAndCause() throws Exception {
        Path dir = paths.serverScripts().resolve("src");
        Files.writeString(dir.resolve("dynamic-bad.mjs"),
                "export const value = 1;\nexport const value = 2;\n");
        Files.writeString(dir.resolve("dynamic-link-entry.mjs"),
                "const pending = await import('./dynamic-bad.mjs');\n"
                        + "export { pending };\n");

        ExecutionException failure = assertThrows(ExecutionException.class,
                () -> host.loadEntryAsync("./server_scripts/src/dynamic-link-entry.mjs")
                        .get(10, TimeUnit.SECONDS));

        NekoModuleError staged = NekoModulePipelinePrepareTest.assertStaged(
                failure, NekoModuleError.Stage.LINK, NekoModuleError.OWNER_RESOLUTION_CACHE);
        assertNotNull(staged.getCause(), "literal dynamic import link failure must retain its cause");
        assertTrue(String.valueOf(staged.sourcePath()).replace('\\', '/').endsWith("dynamic-bad.mjs"), staged.detail());
    }

    @Test
    void sharedDependencyEvaluatesOnceAcrossEntries() throws Exception {
        Path dir = paths.serverScripts().resolve("src");
        Files.writeString(dir.resolve("shared-dep.cjs"),
                "globalThis.__sharedDepLoads = (globalThis.__sharedDepLoads || 0) + 1;\n"
                        + "module.exports = {};\n");
        Files.writeString(dir.resolve("shared-entry-one.cjs"), "require('./shared-dep.cjs');\nmodule.exports = 1;\n");
        Files.writeString(dir.resolve("shared-entry-two.cjs"), "require('./shared-dep.cjs');\nmodule.exports = 2;\n");

        host.loadEntry("./server_scripts/src/shared-entry-one.cjs");
        host.loadEntry("./server_scripts/src/shared-entry-two.cjs");

        Value loads = context.eval("js", "globalThis.__sharedDepLoads");
        assertEquals(1, loads.asInt(), "跨入口共享依赖只求值一次（同一模块身份）");
    }

    @Test
    void separateHostsKeepVirtualSourcesAndSourceMapsPrivate() throws Exception {
        NekoModulePipelineCache otherCache = new NekoModulePipelineCache(
                new NekoModulePipeline(ScriptCompilersPoint.createBundledRegistry(), SandboxConfig.defaultConfig()),
                new SourceMapRegistry(paths.root()), new NekoEsmVirtualModuleRegistry(paths.root()),
                NekoTrustContext.local());
        try (Context otherContext = Context.newBuilder("js").allowAllAccess(true).build()) {
            NekoScriptModuleLoaderHost otherHost = new NekoScriptModuleLoaderHost(otherContext,
                    new NekoModuleResolver(paths.gameDir(), paths.root(), paths.nodeModules(),
                            ScriptFilePolicy.legacyRuntime()), otherCache);
            String moduleId = "server_scripts/src/host-isolation.mjs";
            Path firstVirtual = Path.of(cache.virtualModules().register(moduleId, "export const owner = 'first';"));
            Path secondVirtual = Path.of(otherCache.virtualModules().register(moduleId, "export const owner = 'second';"));

            String firstMap = sourceMapWithContent("server_scripts/src/host-isolation.ts", "first source");
            String secondMap = sourceMapWithContent("server_scripts/src/host-isolation.ts", "second source");
            cache.sourceMaps().register("server_scripts/src/host-isolation.ts", firstMap, 0);
            otherCache.sourceMaps().register("server_scripts/src/host-isolation.ts", secondMap, 0);

            assertEquals(firstVirtual, secondVirtual, "the virtual URI is deterministic across hosts");
            assertTrue(cache.virtualModules().source(firstVirtual).contains("first"));
            assertTrue(otherCache.virtualModules().source(secondVirtual).contains("second"));
            assertEquals("first source", cache.sourceMaps().getMappedPosition(
                    "server_scripts/src/host-isolation.ts", 1, 1).sourceContent);
            assertEquals("second source", otherCache.sourceMaps().getMappedPosition(
                    "server_scripts/src/host-isolation.ts", 1, 1).sourceContent);

            cache.clear();

            assertTrue(otherCache.virtualModules().source(secondVirtual).contains("second"));
            assertEquals("second source", otherCache.sourceMaps().getMappedPosition(
                    "server_scripts/src/host-isolation.ts", 1, 1).sourceContent);
        } finally {
            otherCache.clear();
        }
    }

    @Test
    void esmNamespaceIdentityHoldsAcrossImports() throws Exception {
        Path dir = paths.serverScripts().resolve("src");
        Files.writeString(dir.resolve("ns-dep.mjs"), "export const tag = 'ns';\n");
        Files.writeString(dir.resolve("ns-entry-one.mjs"),
                "import * as ns from './ns-dep.mjs';\n"
                        + "globalThis.__nsOne = ns;\n"
                        + "export const tag = ns.tag;\n");
        Files.writeString(dir.resolve("ns-entry-two.mjs"),
                "import * as ns from './ns-dep.mjs';\n"
                        + "globalThis.__nsTwo = ns;\n"
                        + "export const tag = ns.tag;\n");

        Value first = asValue(host.loadEntry("./server_scripts/src/ns-entry-one.mjs"));
        Value second = asValue(host.loadEntry("./server_scripts/src/ns-entry-two.mjs"));

        assertEquals("ns", first.getMember("tag").asString());
        assertEquals("ns", second.getMember("tag").asString());
        Value identical = context.eval("js", "globalThis.__nsOne === globalThis.__nsTwo");
        assertTrue(identical.asBoolean(), "同一 ESM 模块的命名空间身份必须一致");
    }

    @Test
    void esmDuplicateExportFailsLinkWithLocation() throws Exception {
        Path dir = paths.serverScripts().resolve("src");
        Files.writeString(dir.resolve("dup-entry.mjs"),
                "export const value = 1;\n"
                        + "export const value = 2;\n");

        IOException failure = assertThrows(IOException.class,
                () -> host.loadEntry("./server_scripts/src/dup-entry.mjs"));

        NekoModuleError staged = NekoModulePipelinePrepareTest.assertStaged(
                failure, NekoModuleError.Stage.LINK, NekoModuleError.OWNER_RESOLUTION_CACHE);
        NekoEsmLinkException link =
                assertInstanceOf(NekoEsmLinkException.class, staged.getCause());
        assertNotNull(link.diagnostic().file(), "link 失败必须携带源文件");
        assertTrue(link.diagnostic().file().toString().replace('\\', '/').endsWith("dup-entry.mjs"),
                "was: " + link.diagnostic());
    }

    @Test
    void crossImportRuntimeErrorKeepsModuleIdentity() throws Exception {
        Path dir = paths.serverScripts().resolve("src");
        Files.writeString(dir.resolve("exec-inner.cjs"), "throw new Error('leaf-boom');\n");
        Files.writeString(dir.resolve("exec-outer.cjs"), "require('./exec-inner.cjs');\n");

        IOException failure = assertThrows(IOException.class,
                () -> host.loadEntry("./server_scripts/src/exec-outer.cjs"));

        NekoModuleError staged = NekoModulePipelinePrepareTest.assertStaged(
                failure, NekoModuleError.Stage.EXECUTE, NekoModuleError.OWNER_EXECUTION);
        assertTrue(String.valueOf(staged.getMessage()).contains("leaf-boom"), String.valueOf(staged));
        // Native CJS also publishes an identity source map; sourceURL remains an execution fallback.
        String stack = stackText(staged);
        assertTrue(stack.contains("exec-inner.cjs"), "跨 import 错误栈必须保留来源模块身份: " + stack);
        assertTrue(stack.matches("(?s).*exec-inner\\.cjs:\\d+.*"),
                "跨 import 错误栈必须保留来源行列: " + stack);
    }

    private static String stackText(Throwable failure) {
        StringWriter writer = new StringWriter();
        failure.printStackTrace(new PrintWriter(writer));
        return writer.toString().replace('\\', '/');
    }

    @Test
    void authoredPackPathsKeepTheirFullPrefixAndDoNotCollide() {
        Path root = paths.root();
        String global = NekoModuleError.displayPath(root.resolve("packs/one/server_scripts/shared.js"));
        String world = NekoModuleError.displayPath(root.resolveSibling(
                "save/nekojs_packs/two/server_scripts/shared.js"));
        String remote = NekoModuleError.displayPath(root.resolve(
                "server_packs/bucket/three/server_scripts/shared.js"));

        assertEquals("packs/one/server_scripts/shared.js", global);
        assertEquals("nekojs_packs/two/server_scripts/shared.js", world);
        assertEquals("server_packs/bucket/three/server_scripts/shared.js", remote);
        assertTrue(!global.equals(world));
        assertTrue(!global.equals(remote));
    }

    private static String sourceMapWithContent(String sourcePath, String content) {
        return "{\"version\":3,\"file\":\"host-isolation.js\",\"sources\":[\"" + sourcePath
                + "\"],\"sourcesContent\":[\"" + content
                + "\"],\"names\":[],\"mappings\":\"AAAA\"}";
    }

    @Test
    void loadEntryRuntimeFailureKeepsTranspiledModuleSourceLocation() throws Exception {
        Path dir = paths.serverScripts().resolve("src");
        Path ts = dir.resolve("map-leaf.ts");
        String source = "const label: string = 'leaf';\n"
                + "throw new Error('ts-leaf-boom');\n"
                + "export const out: number = 42;\n";
        Files.writeString(ts, source);

        IOException failure = assertThrows(IOException.class,
                () -> host.loadEntry("./server_scripts/src/map-leaf.ts"));

        NekoModuleError staged = NekoModulePipelinePrepareTest.assertStaged(
                failure, NekoModuleError.Stage.EXECUTE, NekoModuleError.OWNER_EXECUTION);
        PolyglotException guestFailure = assertInstanceOf(PolyglotException.class, staged.getCause());
        assertTrue(staged.getMessage().contains("ts-leaf-boom"), String.valueOf(staged));
        assertEquals("server_scripts/src/map-leaf.ts", staged.sourcePath().replace('\\', '/'));
        assertEquals(2, staged.sourceLine(), "the exposed error must carry the authored line");
        assertTrue(staged.sourceColumn() > 0, "the exposed error must carry the authored column");
        assertEquals("server_scripts/src/map-leaf.ts", staged.moduleId().replace('\\', '/'));
        assertNotNull(guestFailure, "the exposed diagnostic must retain the guest cause");
    }

    @Test
    void crossImportTranspiledRuntimeFailureExposesAuthoredLocationAtLoadEntry() throws Exception {
        Path dir = paths.serverScripts().resolve("src");
        Path inner = dir.resolve("map-import-inner.ts");
        Path outer = dir.resolve("map-import-outer.ts");
        Files.writeString(inner, "const label: string = 'inner';\n"
                + "throw new Error('ts-import-boom');\n"
                + "export const out: number = 42;\n");
        Files.writeString(outer, "import { out } from './map-import-inner.ts';\n"
                + "export const value = out;\n");

        IOException failure = assertThrows(IOException.class,
                () -> host.loadEntry("./server_scripts/src/map-import-outer.ts"));

        NekoModuleError staged = NekoModulePipelinePrepareTest.assertStaged(
                failure, NekoModuleError.Stage.EXECUTE, NekoModuleError.OWNER_EXECUTION);
        assertTrue(staged.getMessage().contains("ts-import-boom"), String.valueOf(staged));
        assertEquals("server_scripts/src/map-import-inner.ts", staged.sourcePath().replace('\\', '/'), staged.detail());
        assertEquals(2, staged.sourceLine(), staged.detail());
        assertTrue(staged.sourceColumn() > 0, staged.detail());
        assertEquals("server_scripts/src/map-import-inner.ts", staged.moduleId().replace('\\', '/'), staged.detail());
        assertNotNull(staged.getCause());
    }

    @Test
    void rewrittenStaticImportRuntimeFailureMapsToAuthoredLocation() throws Exception {
        Path dir = paths.serverScripts().resolve("src");
        Files.writeString(dir.resolve("map-static-child.mjs"), "export const value = 1;\n");
        Path entry = dir.resolve("map-static-entry.mjs");
        String source = "import { value } from './map-static-child.mjs'; throw new Error('static-rewrite-boom');\n";
        Files.writeString(entry, source);

        IOException failure = assertThrows(IOException.class,
                () -> host.loadEntry("./server_scripts/src/map-static-entry.mjs"));

        NekoModuleError staged = NekoModulePipelinePrepareTest.assertStaged(
                failure, NekoModuleError.Stage.EXECUTE, NekoModuleError.OWNER_EXECUTION);
        assertEquals("server_scripts/src/map-static-entry.mjs", staged.sourcePath().replace('\\', '/'));
        assertEquals(1, staged.sourceLine(), staged.detail());
        assertTrue(staged.sourceColumn() > 0 && staged.sourceColumn() <= source.stripTrailing().length(),
                staged.detail());
        assertNotNull(staged.getCause());
    }

    @Test
    void rewrittenDynamicImportRuntimeFailureMapsToAuthoredLocation() throws Exception {
        Path dir = paths.serverScripts().resolve("src");
        Files.writeString(dir.resolve("map-dynamic-child.mjs"), "export const value = 1;\n");
        Path entry = dir.resolve("map-dynamic-entry.mjs");
        String source = "const child = await import('./map-dynamic-child.mjs'); throw new Error('dynamic-rewrite-boom');\n";
        Files.writeString(entry, source);

        ExecutionException failure = assertThrows(ExecutionException.class,
                () -> host.loadEntryAsync("./server_scripts/src/map-dynamic-entry.mjs")
                        .get(10, TimeUnit.SECONDS));

        NekoModuleError staged = NekoModulePipelinePrepareTest.assertStaged(
                failure, NekoModuleError.Stage.EXECUTE, NekoModuleError.OWNER_EXECUTION);
        assertEquals("server_scripts/src/map-dynamic-entry.mjs", staged.sourcePath().replace('\\', '/'));
        assertEquals(1, staged.sourceLine(), staged.detail());
        assertTrue(staged.sourceColumn() > 0 && staged.sourceColumn() <= source.stripTrailing().length(),
                staged.detail());
        assertNotNull(staged.getCause());
    }

    @Test
    void rewrittenTypeScriptImportThenThrowKeepsCompilerAuthoredLocation() throws Exception {
        Path dir = paths.serverScripts().resolve("src");
        Files.writeString(dir.resolve("map-ts-rewrite-child.ts"), "export const value: number = 1;\n");
        Path entry = dir.resolve("map-ts-rewrite-entry.ts");
        Files.writeString(entry, "import { value } from './map-ts-rewrite-child.ts';\n"
                + "const marker: number = value;\n"
                + "throw new Error('ts-rewrite-boom');\n");

        IOException failure = assertThrows(IOException.class,
                () -> host.loadEntry("./server_scripts/src/map-ts-rewrite-entry.ts"));

        NekoModuleError staged = NekoModulePipelinePrepareTest.assertStaged(
                failure, NekoModuleError.Stage.EXECUTE, NekoModuleError.OWNER_EXECUTION);
        assertEquals("server_scripts/src/map-ts-rewrite-entry.ts", staged.sourcePath().replace('\\', '/'));
        assertEquals(3, staged.sourceLine(), staged.detail());
        assertTrue(staged.sourceColumn() > 0
                        && staged.sourceColumn() <= "throw new Error('ts-rewrite-boom');".length(),
                staged.detail());
        assertEquals(staged.sourcePath(), staged.moduleId(), "module id must remain the authored module identity");
    }

    @Test
    void rewrittenJsxImportThenThrowKeepsCompilerAuthoredLocation() throws Exception {
        Path dir = paths.serverScripts().resolve("src");
        Files.writeString(dir.resolve("map-jsx-rewrite-child.mjs"), "export const value = 1;\n");
        Path entry = dir.resolve("map-jsx-rewrite-entry.jsx");
        Files.writeString(entry, "import { value } from './map-jsx-rewrite-child.mjs';\n"
                + "if (false) { const view = <div>{value}</div>; }\n"
                + "throw new Error('jsx-rewrite-boom');\n");

        IOException failure = assertThrows(IOException.class,
                () -> host.loadEntry("./server_scripts/src/map-jsx-rewrite-entry.jsx"));

        NekoModuleError staged = NekoModulePipelinePrepareTest.assertStaged(
                failure, NekoModuleError.Stage.EXECUTE, NekoModuleError.OWNER_EXECUTION);
        assertEquals("server_scripts/src/map-jsx-rewrite-entry.jsx", staged.sourcePath().replace('\\', '/'));
        assertEquals(3, staged.sourceLine(), staged.detail());
        assertTrue(staged.sourceColumn() > 0
                        && staged.sourceColumn() <= "throw new Error('jsx-rewrite-boom');".length(),
                staged.detail());
    }

    @Test
    void esmImportingFailingCjsChildPreservesChildDiagnosticAcrossNativeImport() throws Exception {
        Path dir = paths.serverScripts().resolve("src");
        Files.writeString(dir.resolve("esm-cjs-child.js"), "const x = 1;\nthrow new Error('child-cjs-boom');\n");
        Files.writeString(dir.resolve("esm-cjs-entry.js"), "import './esm-cjs-child.js';\nconsole.log('unreachable');\n");

        Throwable failure = assertThrows(CompletionException.class,
                () -> host.loadEntryAsync("./server_scripts/src/esm-cjs-entry.js").join());

        NekoModuleError staged = NekoModulePipelinePrepareTest.assertStaged(
                failure, NekoModuleError.Stage.EXECUTE, NekoModuleError.OWNER_EXECUTION);
        assertEquals("server_scripts/src/esm-cjs-child.js", staged.sourcePath().replace('\\', '/'));
        assertEquals(2, staged.sourceLine(), staged.detail());
        assertTrue(String.valueOf(staged.getMessage()).contains("child-cjs-boom"), staged.detail());
        assertFalse(String.valueOf(staged.getMessage()).contains("NekoModuleError.execute"), staged.detail());
        assertFalse(String.valueOf(staged.getMessage()).contains("__neko_error_text"), staged.detail());
    }

    private static Value asValue(Object exports) {
        assertTrue(exports instanceof Value, "host 应返回 guest Value, was: " + exports);
        return (Value) exports;
    }

}
