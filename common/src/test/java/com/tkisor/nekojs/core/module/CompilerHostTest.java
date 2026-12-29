package com.tkisor.nekojs.core.module;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.api.compiler.FrontendSemantics;
import com.tkisor.nekojs.api.event.ScriptBindingSchema;
import com.tkisor.nekojs.api.module.ScriptModule;
import com.tkisor.nekojs.core.NekoSharedHostAccess;
import com.tkisor.nekojs.core.compiler.ScriptCompilerRegistry;
import com.tkisor.nekojs.core.compiler.python.PythonTranspilerPlugin;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.config.SandboxConfigLoader;
import com.tkisor.nekojs.core.error.DefaultErrorTracker;
import com.tkisor.nekojs.core.error.SourceMapRegistry;
import com.tkisor.nekojs.core.fs.NekoJSFileSystem;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.fs.SandboxPolicy;
import com.tkisor.nekojs.core.node.BundledModules;
import com.tkisor.nekojs.core.node.NekoNodeModuleInstaller;
import com.tkisor.nekojs.core.node.NekoNodeRuntime;
import com.tkisor.nekojs.core.plugin.NekoCommonBuiltinPlugin;
import com.tkisor.nekojs.core.plugin.ScriptCompilersPoint;
import com.tkisor.nekojs.core.ui.BuiltinUiRuntime;
import com.tkisor.nekojs.testfixture.I18nTestFacade;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import graal.graalvm.polyglot.Context;
import graal.graalvm.polyglot.Engine;
import graal.graalvm.polyglot.Value;
import graal.graalvm.polyglot.io.IOAccess;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/// Uses the normal by-extension registrations, the sandbox filesystem and the installed runtime.
class CompilerHostTest {
    @TempDir Path gameDir;
    private final List<ScriptBindingSchema.Diagnostic> diagnostics = new ArrayList<>();
    private final ScriptBindingSchema.View view = new ScriptBindingSchema.View(Map.of(), Set.of(), diagnostics::add);
    private final SandboxConfig config = new SandboxConfig(false, false, false, false, true, true, true, false);
    private NekoJSPaths paths;
    private ScriptCompilerRegistry registry;
    private NekoModulePipelineCache root;

    @BeforeEach void setup() throws Exception {
        TestPlatformInit.ensureInitialized();
        paths = NekoJSPaths.fromGameDir(gameDir);
        paths.initFolders();
        registry = ScriptCompilerRegistry.createRuntimeRegistry();
        new NekoCommonBuiltinPlugin().registerScriptCompilers(registry);
        new PythonTranspilerPlugin().registerScriptCompilers(registry);
        registry.freeze();
        root = new NekoModulePipelineCache(new NekoModulePipeline(registry, config),
                new SourceMapRegistry(paths.root()), new NekoEsmVirtualModuleRegistry(paths.root()), NekoTrustContext.local());
    }

    @AfterEach void cleanup() {
        if (root != null) root.close();
    }

    private class Generation implements AutoCloseable {
        final NekoModulePipelineCache cache;
        final Context context;
        final NekoNodeRuntime runtime;
        final NekoScriptModuleLoaderHost host;

        Generation() {
            this(root, config);
        }

        Generation(NekoModulePipelineCache owner, SandboxConfig config) {
            cache = owner.openSession(ScriptType.TEST, view);
            IOAccess io = IOAccess.newBuilder().fileSystem(new NekoJSFileSystem(paths.root(),
                    new SandboxPolicy(config, paths), paths, cache)).build();
            context = Context.newBuilder("js").allowAllAccess(true).allowIO(io).build();
            runtime = NekoNodeModuleInstaller.install(context, ScriptType.TEST, paths,
                    new DefaultErrorTracker(paths, config), config, cache);
            host = context.getBindings("js").getMember("__nekoScriptModuleLoaderHost").asHostObject();
        }

        Value load(String entry) throws IOException {
            return (Value) host.loadEntry(paths.testScripts().resolve(entry).toString());
        }

        @Override public void close() {
            try { runtime.close(); }
            finally { context.close(); cache.close(); }
        }
    }

    private Path write(String file, String text) throws IOException {
        return Files.writeString(paths.testScripts().resolve(file), text);
    }

    @Test void deferredImportsLinkEarlyAndShareTheLiveNamespaceUntilReload() throws Exception {
        var leaf = write("leaf.ts", """
                globalThis.loaded = (globalThis.loaded ?? 0) + 1
                export let sample = 3
                export function bump() { sample++ }
                export const then = 'hidden'
                """);
        write("other.ts", "import defer * as later from './leaf.ts'; export { later }");
        var entry = write("delay.ts", """
                import defer * as lazy from './leaf.js'
                import { later } from './other.ts'
                export const identity = lazy === later
                export const tag = Object.prototype.toString.call(lazy)
                export const ignoresThen = lazy.then === undefined
                export const before = globalThis.loaded ?? 0
                export const initial = lazy.sample
                later.bump()
                export const changed = lazy.sample
                export const after = globalThis.loaded
                export const names = Object.keys(later).join(',')
                export const readonly = !Reflect.set(lazy, 'sample', 12)
                export function read() { return lazy.sample }
                """);
        try (var scripts = new Generation()) {
            var result = scripts.load("delay.ts");
            assertTrue(result.getMember("identity").asBoolean());
            assertTrue(result.getMember("ignoresThen").asBoolean());
            assertEquals("[object Deferred Module]", result.getMember("tag").asString());
            assertEquals(0, result.getMember("before").asInt());
            assertEquals(3, result.getMember("initial").asInt());
            assertEquals(4, result.getMember("changed").asInt());
            assertEquals(1, result.getMember("after").asInt());
            assertEquals("bump,sample", result.getMember("names").asString());
            assertTrue(result.getMember("readonly").asBoolean());
            assertEquals(4, result.invokeMember("read").asInt());
            assertEquals(List.of("test_scripts/delay.ts"), scripts.host.affectedEntries(leaf.toString()));
            Files.writeString(leaf, "export let sample = 10; export function bump() { sample++ }");
            scripts.host.invalidateAffectedModules(leaf.toString());
            result = scripts.load("delay.ts");
            assertEquals(11, result.invokeMember("read").asInt());
            assertThrows(IOException.class, () -> scripts.host.deferredNamespace(entry.toString()));
        }
    }

    @Test void deferredErrorsAreMemoizedAndMissingModulesStillFailToLink() throws Exception {
        write("broken.ts", "globalThis.count = (globalThis.count ?? 0) + 1; throw Error('broken'); export const value = 1");
        write("lazy.mjs", """
                import defer * as data from './broken.ts';
                export const before = globalThis.count ?? 0;
                const problems = [];
                for (let i = 0; i < 2; i++) {
                    try { data.value; } catch (e) { problems.push(e) }
                }
                export const result = [problems.length, problems[0] === problems[1], globalThis.count].join(',');
                """);
        write("poison.ts", "throw Error('deferred'); export const value = 2");
        write("callback.ts", """
                import defer * as data from './poison.ts'
                export function read() {
                    try { return data.value }
                    catch (error) { return error.message }
                }
                """);
        write("uncaught.ts", "import defer * as data from './broken.ts'; data.value");
        write("real.ts", "import defer * as data from './broken.ts'; try { data.value } catch {} throw Error('outer')");
        write("missing.ts", "import defer * as pending from './unknown.ts'; export const x = 2");
        write("normal.ts", "export default 3");
        write("called.ts", "import defer from './normal.ts'; export const value = defer");
        try (var scripts = new Generation()) {
            var callback = scripts.load("callback.ts");
            Value result = scripts.load("lazy.mjs");
            assertEquals("deferred", callback.invokeMember("read").asString());
            assertEquals(0, result.getMember("before").asInt());
            assertEquals("2,true,1", result.getMember("result").asString());
            assertTrue(assertThrows(IOException.class, () -> scripts.load("uncaught.ts")).getMessage().contains("broken"));
            assertTrue(assertThrows(IOException.class, () -> scripts.load("real.ts")).getMessage().contains("outer"));
            assertThrows(IOException.class, () -> scripts.load("missing.ts"));
            assertEquals(3, scripts.load("called.ts").getMember("value").asInt());
        }
    }

    @Test void deferredGraphsWaitForAsyncDescendantsBeforeReadingSyncParents() throws Exception {
        write("async.ts", "await Promise.resolve(); globalThis.trace = 'async'; export const n = 10");
        write("sync.ts", "import { n } from './async.ts'; globalThis.trace += ':sync'; export const x = n + 1");
        Path entry = write("late.ts", """
                import defer * as late from './sync.ts'
                const trace = globalThis.trace
                export const result = [trace, late.x, globalThis.trace].join('|')
                """);
        try (var scripts = new Generation()) {
            assertThrows(IOException.class, () -> scripts.load("late.ts"));
            Value module = (Value) scripts.host.loadEntryAsync(entry.toString()).get(10, TimeUnit.SECONDS);
            assertEquals("async|11|async:sync", module.getMember("result").asString());
        }
    }

    @Test void dynamicImportsTrackTransitiveStaticEdgesAcrossLanguagesAndReloads() throws Exception {
        Path leaf = write("leaf.ts", "export const value = 42;");
        write("middle.py", "from leaf import value\nanswer = value\n");
        write("target.ts", "export { answer } from './middle.py';");
        Path entry = write("entry.ts", """
                const name = './target.ts';
                export const result = (await import(name)).answer;
                """);
        try (var scripts = new Generation()) {
            var host = scripts.host;
            Value first = (Value) host.loadEntryAsync(entry.toString()).get(10, TimeUnit.SECONDS);
            assertEquals(42, first.getMember("result").asInt());
            assertEquals(List.of("test_scripts/entry.ts"), host.affectedEntries(leaf.toString()));
            Files.writeString(leaf, "export const value = 43;");
            host.invalidateAffectedModules(leaf.toString());
            Value next = (Value) host.loadEntryAsync(entry.toString()).get(10, TimeUnit.SECONDS);
            assertEquals(43, next.getMember("result").asInt());
        }
    }

    @Test void dynamicImportsUseTheModuleHostAndRejectFailuresAsPromises() throws Exception {
        write("value.ts", "export const value = 42;");
        Path entry = write("entry.ts", """
                function load(String, globalThis, id) { return import(id); }
                const missing = import('./missing.ts');
                const indirect = load(() => './value.ts', null, './missing.ts');
                const invalid = load(null, null, {toString() { throw Error('conversion'); }});
                const valid = load(() => './missing.ts', null, './value.ts');
                export const promises = [missing, indirect, invalid, valid].every(p => p instanceof Promise);
                export const results = (await Promise.allSettled([missing, indirect, invalid, valid]))
                    .map(p => p.status).join(',');
                export const result = (await valid).value;
                """);
        try (var scripts = new Generation()) {
            Value module = (Value) scripts.host.loadEntryAsync(entry.toString()).get(10, TimeUnit.SECONDS);
            assertTrue(module.getMember("promises").asBoolean());
            assertEquals("rejected,rejected,rejected,fulfilled", module.getMember("results").asString());
            assertEquals(42, module.getMember("result").asInt());
        }
    }

    @Test void importMetaHasOneWritableIdentityPerModuleAndGeneration() throws Exception {
        Path entry = write("meta.ts", """
                const original = import.meta;
                export const initial = [original.url, import.meta['url'], import.meta.url];
                export const same = original === import.meta && Object.getPrototypeOf(original) === null;
                export const resolve = original.resolve === import.meta.resolve;
                import.meta.url = 'custom';
                export const changed = original.url;
                """);
        try (var scripts = new Generation()) {
            for (int run = 0; run < 2; run++) {
                Value module = scripts.load("meta.ts");
                for (int i = 0; i < 3; i++) {
                    assertEquals(entry.toUri().toString(), module.getMember("initial").getArrayElement(i).asString());
                }
                assertTrue(module.getMember("same").asBoolean());
                assertTrue(module.getMember("resolve").asBoolean());
                assertEquals("custom", module.getMember("changed").asString());
                scripts.host.invalidateAffectedModules(entry.toString());
            }
        }
    }

    @Test void caughtOptionalDependenciesDoNotMaskLaterFailures() throws Exception {
        write("entry.cjs", """
                try { require('./optional.cjs'); } catch (error) {}
                throw Error('actual failure');
                """);
        Path async = write("async.ts", """
                export {};
                try { await import('./optional.ts'); } catch (error) {}
                throw Error('actual failure');
                """);
        try (var scripts = new Generation()) {
            var sync = assertThrows(NekoModuleError.class, () -> scripts.load("entry.cjs"));
            assertEquals(NekoModuleError.Stage.EXECUTE, sync.stage());
            assertTrue(sync.getMessage().contains("actual failure"), sync::getMessage);
            var failure = assertThrows(java.util.concurrent.ExecutionException.class,
                    () -> scripts.host.loadEntryAsync(async.toString()).get(10, TimeUnit.SECONDS));
            var staged = assertInstanceOf(NekoModuleError.class, failure.getCause());
            assertEquals(NekoModuleError.Stage.EXECUTE, staged.stage());
            assertTrue(staged.getMessage().contains("actual failure"), staged::getMessage);
        }
    }

    @Test void multilineRequestsAndSharedStarOriginsResolveOnce() throws Exception {
        write("base.ts", """
                export const first = 1,
                    answer = 42
                """);
        write("left.ts", """
                import
                  { answer as local }
                  from './b\\u0061se.ts'
                export { local as result }
                """);
        write("right.ts", """
                export { answer as result }
                  /* path */ from
                  './b\\u{61}se.ts'
                """);
        write("hub.ts", """
                export * from './left.ts'
                export * from './right.ts'
                export * from './right.ts'
                """);
        write("read.ts", "import { result } from './hub.ts'; export default result;");
        write("other.ts", "export const result = 42;");
        write("ambiguous.ts", "export * from './left.ts'; export * from './other.ts';");
        write("invalid.ts", "import { result } from './ambiguous.ts'; export default result;");
        try (var scripts = new Generation()) {
            assertEquals(42, scripts.load("read.ts").getMember("default").asInt());
            var failure = assertThrows(NekoModuleError.class, () -> scripts.load("invalid.ts"));
            assertTrue(failure.getMessage().contains("Ambiguous ESM star export"), failure::getMessage);
        }
    }

    @Test void hoistedVariablesCanShareParametersButLexicalBindingsCannot() throws Exception {
        write("vars.ts", """
                export function fromBlock(a: number) { if (a) { var a = 9; } return a; }
                export function direct(a: number) { var a = 2; return a; }
                """);
        write("bad.mjs", "export function bad(a) { let a = 2; return a; }");
        try (var scripts = new Generation()) {
            var good = scripts.load("vars.ts");
            assertEquals(9, good.getMember("fromBlock").execute(1).asInt());
            assertEquals(2, good.getMember("direct").execute(1).asInt());
            assertThrows(NekoModuleError.class, () -> scripts.load("bad.mjs"));
        }
    }

    @Test void commonJsFileNamespaceIncludesLiteralKeysAndReservedNames() throws Exception {
        write("bridge.js", """
                #!/usr/bin/env node
                module.exports = { answer: 42, namespace: 7, 'key-name': 3 };
                module.exports.delete = 2;
                module.exports['class'] = 4;
                """);
        write("fromjs.ts", """
                import value, * as all from './bridge.js';
                import { delete as drop, namespace as n, 'key-name' as key } from './bridge.js';
                export const result = [all.answer, n, drop, key, all.class, value === all.default].join(',');
                """);
        write("frompy.py", "import bridge\nanswer = bridge.answer\n");
        try (var scripts = new Generation()) {
            assertEquals("42,7,2,3,4,true", scripts.load("fromjs.ts").getMember("result").asString());
            assertEquals(42, scripts.load("frompy.py").getMember("answer").asInt());
        }
    }

    @Test void jsonAttributesAreCheckedBeforeLoadingTheSyntheticModule() throws Exception {
        write("data.json", "{\"answer\":42}");
        write("data.ts", "export default {answer: 13}");
        write("json.ts", """
                import data from './data.json' with { 'type': 'json', }
                export { default as other } from './data.json' with { type: "json" }
                export const result = data.answer;
                """);
        write("mismatch.ts", "import data from './data.ts' with {type:'json'}; export default data;");
        write("unknown.ts", "import data from './data.json' with {type:'css'}; export default data;");
        try (var scripts = new Generation()) {
            Value good = scripts.load("json.ts");
            assertEquals(42, good.getMember("result").asInt());
            assertEquals(42, good.getMember("other").getMember("answer").asInt());
            assertThrows(NekoModuleError.class, () -> scripts.load("mismatch.ts"));
            assertThrows(NekoModuleError.class, () -> scripts.load("unknown.ts"));
        }
    }

    @Test void dynamicJsonOptionsAreEvaluatedOnceAndInvalidOptionsRejectBeforeExecution() throws Exception {
        write("data.json", "{\"answer\":42}");
        write("side.ts", "globalThis.ran = true; export default 1;");
        var entry = write("reader.ts", """
                const trace = [];
                const name = {toString() { trace.push('name'); return './data.json'; }};
                const options = {get with() { trace.push('with'); return {type: 'json'}; }};
                const good = await import(name, options);
                export const answer = good.default.answer;
                const results = await Promise.allSettled([
                    import('./side.ts', {with: {type: 'json'}}),
                    import('./data.json', {with: {type: 'css'}}),
                    import('./data.json', {with: null}),
                    import('./data.json', {get with(){ throw Error('getter'); }}),
                    import('./data.json', 1),
                    import('./data.json', {with: {}})
                ]);
                export const statuses = results.map(r => r.status).join(',');
                export const order = trace.join(',');
                export const ran = !!globalThis.ran;
                """);
        try (var scripts = new Generation()) {
            Value result = (Value) scripts.host.loadEntryAsync(entry.toString()).get(10, TimeUnit.SECONDS);
            assertEquals(42, result.getMember("answer").asInt());
            assertEquals("name,with", result.getMember("order").asString());
            assertEquals("rejected,rejected,rejected,rejected,rejected,fulfilled", result.getMember("statuses").asString());
            assertFalse(result.getMember("ran").asBoolean());
        }
    }

    @Test void jsonImportsAndRequireShareStateUntilTheFileChanges() throws Exception {
        var file = write("state.json", "{\"n\":1}");
        var entry = write("reader.ts", """
                import state from './state.json' with { type: 'json' };
                import { createRequire } from 'node:module';
                const load = createRequire(import.meta.url);
                const other = load('./state.json');
                const dynamic = await import('./state.json');
                export const same = other === state && dynamic.default === state;
                export const initial = state.n;
                other.n += 10;
                export const updated = state.n;
                """);
        try (var scripts = new Generation()) {
            for (int expected = 1; expected <= 2; expected++) {
                Value result = (Value) scripts.host.loadEntryAsync(entry.toString()).get(10, TimeUnit.SECONDS);
                assertTrue(result.getMember("same").asBoolean());
                assertEquals(expected, result.getMember("initial").asInt());
                assertEquals(expected + 10, result.getMember("updated").asInt());
                if (expected == 1) Files.writeString(file, "{\"n\":2}");
            }
        }
    }

    private String title(Value module) {
        Value tree = module.getMember("tree");
        assertEquals("panel", tree.getMember("type").asString());
        return tree.getMember("children").getArrayElement(0).getMember("props").getMember("text").asString();
    }

    @Test void thirdPartyFrontendsReceiveIndependentUserModuleAndUiOptionsAndDefaultToFreshTransforms() throws Exception {
        record Call(String file, CompileOptions options) {}
        var calls = new ArrayList<Call>();
        var plugins = ScriptCompilersPoint.createBundledRegistry();
        for (String extension : List.of(".ts", ".tsx", ".cjs")) {
            var delegate = plugins.capture(extension);
            var semantics = delegate.frontend().semantics();
            plugins.registerFrontend("fixture:" + extension.substring(1), "1", delegate.language().id(),
                    delegate.language().extensions(), (file, source, options) -> {
                        calls.add(new Call(file.getFileName().toString(), options));
                        return delegate.compiler().compile(file, source, options);
                    }, new FrontendSemantics(semantics.source(), semantics.output(), semantics.capabilities()));
        }
        plugins.freeze();
        var settings = new SandboxConfigLoader().load(Files.writeString(paths.engineConfig(), """
                jsxAutomaticRuntime = true
                typeChecking.mode = "off"
                [languagePipelines.".ts"]
                frontend = "fixture:ts"
                [languagePipelines.".tsx"]
                frontend = "fixture:tsx"
                [languagePipelines.".cjs"]
                frontend = "fixture:cjs"
                """), false);
        var pipelines = LanguagePipelineSelection.standalone(plugins, settings);
        assertEquals("nekojs:javascript", pipelines.frontend(".js").frontend().id());
        assertEquals("nekojs:javascript", pipelines.frontend(".mjs").frontend().id());
        var modules = new ScriptModuleCatalog.Builder(plugins);
        var registrar = modules.scopedTo("fixture");
        BundledModules.register(module -> {
            String id = switch (module.id()) {
                case "nekojs/jsx-runtime" -> "fixture:ts";
                case "nekojs:internal/error-dashboard" -> "fixture:tsx";
                default -> module.frontend();
            };
            registrar.register(new ScriptModule(module.id(), module.aliases(), module.filename(), module.source(),
                    id, module.requires(), module.format(), module.api(), module.declarations()));
        });
        registrar.register(ScriptModule.builder("fixture:auto").source("module.ts", "export const x: number = 1;").build());
        var catalog = modules.freeze();
        assertEquals("nekojs:typescript", catalog.module("fixture:auto").capture().frontend().id());
        var entry = write("entry.cjs", "module.exports = 42;");
        var typed = write("user.ts", "const x: number = 42;");
        try (var owner = new NekoModulePipelineCache(new NekoModulePipeline(pipelines),
                new SourceMapRegistry(paths.root()), new NekoEsmVirtualModuleRegistry(paths.root()), NekoTrustContext.local(), catalog);
             var engine = Engine.create("js");
             var ui = new BuiltinUiRuntime(engine, new NekoSharedHostAccess(List.of()).get(), catalog)) {
            for (int generation = 0; generation < 2; generation++) {
                calls.clear();
                try (var scripts = new Generation(owner, settings); var session = ui.open(Runnable::run)) {
                    assertTrue(session.errorDashboardFactory(new I18nTestFacade((key, args) -> key)).canExecute());
                    assertEquals("module.exports = 42;", scripts.cache.prepare(entry).code());
                    assertFalse(scripts.cache.prepare(typed).code().contains(": number"));
                    assertTrue(calls.contains(new Call("entry.cjs", new CompileOptions(CompileOptions.JsxRuntime.AUTOMATIC,
                            false, CompileOptions.Purpose.USER_MODULE, false, catalog.index()))));
                    assertTrue(calls.contains(new Call("user.ts", CompileOptions.AUTOMATIC_JSX.withModules(catalog.index()))));
                    assertFalse(calls.stream().anyMatch(call -> call.file().equals("path.ts") || call.file().equals("module.ts")));
                    assertTrue(calls.contains(new Call("jsx-runtime.ts", CompileOptions.builtin(CompileOptions.Purpose.SCRIPT_MODULE)
                            .withModules(catalog.index()))));
                    assertTrue(calls.contains(new Call("jsx-runtime.ts", CompileOptions.builtin(CompileOptions.Purpose.BUILTIN_UI))));
                    assertTrue(calls.contains(new Call("error-dashboard.tsx", CompileOptions.builtin(CompileOptions.Purpose.BUILTIN_UI))));
                }
            }
        }
    }

    private NekoModulePipelineCache withModules(ScriptModule... modules) {
        var builder = new ScriptModuleCatalog.Builder(registry);
        var registrar = builder.scopedTo("addon");
        for (var module : modules) registrar.register(module);
        BundledModules.register(builder.scopedTo("nekojs"));
        return owner(builder);
    }

    private NekoModulePipelineCache owner(ScriptModuleCatalog.Builder builder) {
        return new NekoModulePipelineCache(new NekoModulePipeline(registry, config), new SourceMapRegistry(paths.root()),
                new NekoEsmVirtualModuleRegistry(paths.root()), NekoTrustContext.local(), builder.freeze());
    }

    @Test void pluginEsmAndCommonJsShareAliasesAcrossImportsAndRequireInEachGeneration() throws Exception {
        var main = ScriptModule.builder("addon:tools/main").alias("addon-tools").source("main.ts", """
                import { twice } from '@addon/math'
                import { plus } from 'addon:increment'
                export let calls: number = 0
                export function compute(n: number): number { calls++; return plus(twice(n)) }
                export default 'ready'
                """).frontend("nekojs:typescript").build();
        var python = ScriptModule.builder("addon:increment").source("increment.py", """
                def plus(n: int) -> int:
                    return n + 1
                """).frontend("nekojs:python").build();
        var math = ScriptModule.builder("addon:math").alias("@addon/math").source("math.cjs", """
                const path = require('node:path')
                module.exports = {
                    twice(n) { return n * 2 }, delete: 9, 'two-words': 10,
                    default: 'label', file: path.basename('abc/file')
                }
                """).format(ScriptModule.Format.COMMON_JS).requires("path").build();
        Files.createDirectories(paths.nodeModules());
        Files.writeString(paths.nodeModules().resolve("addon-tools.js"), "throw Error('Shadow module')");
        var entry = write("consumer.mjs", """
                import label, {compute, calls} from 'addon-tools'
                import * as a from 'addon:tools/main'
                import * as b from 'addon-tools'
                import math, {delete as remove, 'two-words' as quoted} from 'addon:math'
                import {isBuiltin} from 'node:module'
                import * as m from '@addon/math'
                const required = require('addon-tools')
                export const names = quoted === m['two-words'] && quoted === 10 && m.default.default === 'label'
                    && isBuiltin('addon-tools') && !isBuiltin('node:addon-tools')
                export const result = [
                    a === b, a === required, label === required.default, label,
                    math === m.default, math === require('@addon/math'), math.file, remove,
                    calls, compute(6), required.calls, calls
                ].join('|')
                const alias = 'addon-tools'
                export function lookup(id) { return import(id) }
                export const sameDynamicModule = (await lookup(alias)) === a
                export const sameCommonJsDefault = (await import('addon:math')).default === math
                """);
        try (var owner = withModules(main, python, math)) {
            for (int generation = 0; generation < 2; generation++) {
                try (var scripts = new Generation(owner, config)) {
                    var value = (Value) scripts.host.loadEntryAsync(entry.toString()).get(10, TimeUnit.SECONDS);
                    assertEquals("true|true|true|ready|true|true|file|9|0|13|1|1", value.getMember("result").asString());
                    assertEquals(scripts.host.resolveNativeImport(entry.toString(), "addon-tools"),
                            scripts.host.resolveNativeImport(entry.toString(), "addon:tools/main"));
                    assertTrue(value.getMember("names").asBoolean());
                    assertTrue(value.getMember("sameDynamicModule").asBoolean());
                    assertTrue(value.getMember("sameCommonJsDefault").asBoolean());
                    assertThrows(IOException.class, () -> scripts.host.requireFrom(entry.toString(), "nekojs:internal/define"));
                }
            }
        }
    }

    @Test void pythonCanConstructTypeScriptExportsInBothPluginsAndUserScripts() throws Exception {
        var geometry = ScriptModule.builder("example:geometry").source("geometry.ts", """
                export class Point {
                    x: number
                    constructor(x: number) { this.x = x }
                }
                """).build();
        var entry = ScriptModule.builder("example:entry").source("entry.ts", """
                export { Point as Position } from "example:geometry"
                """).build();
        var plugin = ScriptModule.builder("example:points").source("points.py", """
                from nekojs.modules.example.entry import Position
                def point():
                    return Position(3)
                """).frontend("nekojs:python").build();
        write("user.py", """
                from nekojs.modules.example.geometry import Point
                from nekojs.modules.example.points import point
                def total():
                    return Point(3).x + point().x
                """);
        try (var owner = withModules(plugin, entry, geometry); var scripts = new Generation(owner, config)) {
            assertTrue(owner.moduleCatalog().index().isConstructor("example:geometry", "Point"));
            assertTrue(owner.moduleCatalog().index().isConstructor("example:entry", "Position"));
            assertEquals(6, scripts.load("user.py").invokeMember("total").asInt());
        }
    }

    @Test void publicModulesCanInitializeBeforeAnyNodeBootstrap() {
        var builder = new ScriptModuleCatalog.Builder(registry);
        var modules = builder.scopedTo("addon");
        modules.register(ScriptModule.builder("addon:boot").format(ScriptModule.Format.BOOTSTRAP)
                .source("boot.js", "globalThis.seen = globalThis.__nekoScriptRequire('addon:main').result;")
                .requires("addon:main").build());
        modules.register(ScriptModule.builder("addon:main")
                .source("main.ts", "import { n } from 'addon-base'; export const result: number = n + 1;").build());
        modules.register(ScriptModule.builder("addon:base").alias("addon-base")
                .source("base.cjs", "module.exports = { n: 41 };").format(ScriptModule.Format.COMMON_JS).build());
        try (var owner = owner(builder); var scripts = new Generation(owner, config)) {
            assertEquals(42, scripts.context.eval("js", "globalThis.seen").asInt());
            assertFalse(scripts.context.getBindings("js").hasMember("__nekoNodeInternal"));
        }
    }

    @Test void scriptModuleRoutesAreReadOnlyBeforeAndAfterPublication() {
        var attempt = ScriptModule.builder("addon:check").source("check.cjs", """
                const table = globalThis.__nekoScriptModules
                let pending = false
                try {
                    require('addon:check')
                } catch (error) {
                    pending = error.message.includes('NEKO-1038')
                }
                module.exports = pending && Object.isFrozen(table)
                    && !Reflect.defineProperty(table, 'partial', { value: {} })
                    && !Reflect.set(table, 'node:path', {})
                    && !Reflect.set(table, 'addon:check', false)
                    && require('path') === require('node:path')
                """).format(ScriptModule.Format.COMMON_JS).requires("node:path").build();
        try (var owner = withModules(attempt); var scripts = new Generation(owner, config)) {
            assertTrue(scripts.context.eval("js", """
                    (() => {
                        const table = globalThis.__nekoScriptModules
                        return table['addon:check'] === true && !Object.hasOwn(table, 'partial')
                            && !Reflect.set(globalThis, '__nekoScriptRequire', null)
                            && !Reflect.set(globalThis, '__nekoScriptModules', null)
                            && !Reflect.deleteProperty(table, 'node:path')
                            && !Reflect.defineProperty(table, 'late', { value: {} })
                    })()
                    """).asBoolean());
        }
    }

    @Test void generatedImportsAreValidatedBeforeExecutingAnyScriptModule() {
        var main = ScriptModule.builder("addon:main")
                .source("main.ts", "import {x} from 'addon:other'; export const n: number = x;").build();
        var cycle = ScriptModule.builder("addon:other")
                .source("other.js", "export {n as x} from 'addon:main';").build();
        for (var cases : List.of(List.of(main), List.of(main, cycle))) {
            try (var owner = withModules(cases.toArray(ScriptModule[]::new));
                 var session = owner.openSession();
                 var context = Context.newBuilder("js").allowAllAccess(true).build()) {
                var failure = assertThrows(IllegalArgumentException.class, () ->
                        NekoNodeModuleInstaller.install(context, ScriptType.TEST, paths,
                                new DefaultErrorTracker(paths, config), config, session));
                assertTrue(failure.getMessage().contains("addon:main"));
                assertTrue(failure.getMessage().contains("addon:other"));
                assertFalse(context.getBindings("js").hasMember("__nekoScriptModules"));
            }
        }
    }

    @Test void mixedModulesReloadInFreshGenerationsAndRetainTheLastGoodValue() throws Exception {
        String math = """
                globalThis.evaluations = (globalThis.evaluations ?? 0) + 1
                export function twice(x: number): number { return x * 2 }
                """;
        Path file = write("score_math.ts", math);
        var stamp = Files.getLastModifiedTime(file);
        write("logic.py", "from score_math import twice\n\ndef title(n):\n    return f'Count {twice(n)}'\n");
        write("view.jsx", "export function label(text) { return <label text={text} /> }\n");
        write("main.tsx", """
                import { title } from './logic.py'
                import { label } from './view.jsx'
                import './score_math.ts'
                const count: number = 3
                export const tree = <panel>{label(title(count))}</panel>
                export const evaluations = globalThis.evaluations
                """);
        try (var active = new Generation()) {
            Value before = active.load("main.tsx");
            var unchanged = List.of("main.tsx", "logic.py", "view.jsx").stream()
                    .map(paths.testScripts()::resolve).toList();
            var snapshots = new ArrayList<NekoPreparedModule>();
            for (Path path : unchanged) snapshots.add(active.cache.prepare(path));
            var previousMath = active.cache.prepare(file);
            assertEquals("Count 6", title(before));
            assertEquals(1, before.getMember("evaluations").asInt());
            write("score_math.ts", math.replace("* 2", "* 3"));
            Files.setLastModifiedTime(file, stamp);
            try (var next = new Generation()) {
                Value after = next.load("main.tsx");
                for (int i = 0; i < unchanged.size(); i++) {
                    assertSame(snapshots.get(i), next.cache.prepare(unchanged.get(i)), unchanged.get(i).toString());
                }
                assertNotSame(previousMath, next.cache.prepare(file));
                assertEquals("Count 9", title(after));
                assertEquals(1, after.getMember("evaluations").asInt());
                write("score_math.ts", "export const broken: number = 1e+");
                try (var invalid = new Generation()) {
                    var error = assertThrows(IOException.class, () -> invalid.load("main.tsx"));
                    NekoModulePipelinePrepareTest.assertStaged(error, NekoModuleError.Stage.PREPARE,
                            NekoModuleError.OWNER_PREPARATION);
                }
                assertEquals("Count 9", title(after));
            }
            assertEquals("Count 6", title(before));
            write("score_math.ts", math);
            try (var fixed = new Generation()) { assertEquals("Count 6", title(fixed.load("main.tsx"))); }
        }
    }

    @Test void automaticKeyAndSpreadUseTheInstalledRuntime() throws Exception {
        write("order.tsx", """
                const log: string[] = []
                const step = <T,>(name: string, value: T) => { log.push(name); return value }
                const before = { get text() { return step("getter", "hello") } }
                const view = <label {...step("before", before)} key={step("key", 0)}
                    {...step("after", {key: 9, children: "old"})}>{step("child", 1)}</label>
                const fallback = <label key={undefined} {...{key: 42}}/>
                export const result = JSON.stringify([log, view.key, view.props.text, view.children, fallback.key])
                """);
        try (var gen = new Generation()) {
            assertEquals("[[\"before\",\"getter\",\"key\",\"after\",\"child\"],\"0\",\"hello\",[1],\"42\"]",
                    gen.load("order.tsx").getMember("result").asString());
        }
    }

    @Test void schemasRespectLocalTypesEnumMembersAndNamespaceReopening() throws Exception {
        write("models.ts", """
                import {Schema} from "nekojs:types"
                type Port = {port:number}
                namespace Device { export interface Port {id:string} }
                namespace Device { export const input = Schema.of<Port>() }
                class Array<T> { payload!: T }
                function shadow() { class Port { label!: string }; return Schema.of<Port>() }
                interface Root { slot:string }
                interface Left extends Root {}
                interface Right extends Root {}
                interface Data extends Left, Right {slot:"hot"}
                interface Data {value:number}
                enum Mode { Open="open", Closed="closed" }
                enum Index { First=2**3 }
                enum Index { Next=First+1 }
                type A = {kind:Mode.Open, size:number}
                type B = {kind:Mode.Closed, id:string}
                type Events = A | B
                type Box<T=string, U=T> = {value:U}
                const checks = [
                    [Device.input, {id:"x"}, {port:1}],
                    [Schema.of<Device.Port>(), {id:"x"}, {port:1}],
                    [shadow(), {label:"ok"}, {port:1}],
                    [Schema.of<Array<number>>(), {payload:2}, [2]],
                    [Schema.of<Box>(), {value:"s"}, {value:1}],
                    [Schema.of<Index>(), 9, 7],
                    [Schema.of<Mode.Open>(), "open", "closed"],
                    [Schema.of<Data>(), {slot:"hot",value:1}, {slot:"cold",value:1}],
                    [Schema.of<Data>(), {slot:"hot",value:1}, {slot:"hot"}],
                    [Schema.of<Events | A>(), {kind:"open",size:3}, {kind:"open",id:"x"}],
                    [Schema.of<{0x10:number; 1_000:string; 1.0:boolean}>(),
                        {16:1,1000:"x",1:true}, {"0x10":1,"1_000":"x","1.0":true}]
                ];
                export const failures = checks.flatMap(([schema,good,bad],i) =>
                    schema.safeParse(good).ok && !schema.safeParse(bad).ok ? [] : [i]).join(",");
                """);
        try (var gen = new Generation()) {
            assertEquals("", gen.load("models.ts").getMember("failures").asString());
        }
    }

    @Test void schemaExportIsAnOrdinaryValueUsableFromPythonAndJsx() throws Exception {
        write("config.ts", """
                import { Schema as Data } from "nekojs:types"
                enum Mode { Auto = "auto", Manual = "manual" }
                interface Machine { id: string; speed: number; mode: Mode; enabled?: boolean }
                export const machine = Data.of<Machine>()
                export const read = (text: string) => machine.safeParse(JSON.parse(text))
                """);
        write("from_config.py", """
                from config import machine
                def speed(obj):
                    return machine.parse(obj).speed
                """);
        write("schema.jsx", """
                import { speed } from './from_config.py'
                import { read } from './config.ts'
                export const view = <label text={String(speed({id:'mill', speed:8, mode:'auto'}))} />
                export const errors = ['{"id":"a","speed":"8","mode":"auto"}',
                  '{"id":"a","speed":3,"mode":"fast"}','{"id":"a","speed":3,"mode":"auto","enabled":null}']
                  .map(text => read(text).issues[0].path).join(',')
                """);
        try (var gen = new Generation()) {
            Value exports = gen.load("schema.jsx");
            assertEquals("8", exports.getMember("view").getMember("props").getMember("text").asString());
            assertEquals("$.speed,$.mode,$.enabled", exports.getMember("errors").asString());
        }
    }

    @Test void cachedWarningsAreReplayedWithoutChangingExecution() throws Exception {
        Path file = write("warn.ts", "export const n: number = '8'");
        for (int i = 0; i < 2; i++) {
            diagnostics.clear();
            try (var gen = new Generation()) {
                var compiled = gen.cache.prepare(file);
                assertEquals(1, compiled.compilerFindings().size());
                assertEquals(1, diagnostics.size());
                assertTrue(diagnostics.getFirst().throwable().getMessage().contains("expects number"));
                assertEquals("8", gen.load("warn.ts").getMember("n").asString());
            }
        }
    }

    @Test void diagnosticsStayWithTheImportingAndExecutingFiles() throws Exception {
        write("score_math.ts", "export const present = 1");
        write("main.tsx", "import './logic.py'\nexport const tree = <panel/>");
        write("logic.py", "# first\n\n\nfrom score_math import ghost\n");
        try (var gen = new Generation()) {
            var error = NekoModulePipelinePrepareTest.assertStaged(
                    assertThrows(IOException.class, () -> gen.load("main.tsx")),
                    NekoModuleError.Stage.LINK, NekoModuleError.OWNER_RESOLUTION_CACHE);
            assertTrue(error.sourcePath().endsWith("logic.py"), error.detail());
            assertEquals(4, error.sourceLine(), error.detail());
            assertTrue(error.sourceColumn() > 0, error.detail());
            assertTrue(error.getMessage().contains("ghost"));
        }
        write("logic.py", "# another\n\nfrom missing import absent\n");
        try (var gen = new Generation()) {
            var error = NekoModulePipelinePrepareTest.assertStaged(
                    assertThrows(IOException.class, () -> gen.load("main.tsx")),
                    NekoModuleError.Stage.RESOLVE, NekoModuleError.OWNER_RESOLUTION_CACHE);
            assertTrue(error.sourcePath().endsWith("logic.py"), error.detail());
            assertEquals(3, error.sourceLine(), error.detail());
            assertTrue(error.moduleId().contains("missing"));
        }
        write("logic.py", "def lookup(seq, i):\n    return seq[i]\n\nresult = lookup([7], 1)\n");
        try (var gen = new Generation()) {
            var error = NekoModulePipelinePrepareTest.assertStaged(
                    assertThrows(IOException.class, () -> gen.load("main.tsx")),
                    NekoModuleError.Stage.EXECUTE, NekoModuleError.OWNER_EXECUTION);
            assertTrue(error.sourcePath().endsWith("logic.py"), error.detail());
            assertEquals(2, error.sourceLine(), error.detail());
            assertTrue(error.sourceColumn() >= 5, error.detail());
        }
    }

    @Test void typeOnlyModulesRetainTheirFormatWithoutLoadingErasedDependencies() throws Exception {
        write("input.ts", """
                import type { Missing } from './absent.ts'
                globalThis.inputIsEsm = this === undefined
                """);
        write("output.tsx", """
                export interface Spec { name: string }
                globalThis.outputIsEsm = this === undefined
                """);
        write("forward.ts", """
                export type { Missing } from './absent.ts'
                globalThis.forwardIsEsm = this === undefined
                """);
        write("legacy.ts", """
                export type Config = { ok: boolean }
                module.exports = { ok: this !== undefined }
                """);
        write("main.mjs", """
                import './input.ts'
                import './output.tsx'
                import './forward.ts'
                import legacy from './legacy.ts'
                export const modes = [globalThis.inputIsEsm, globalThis.outputIsEsm,
                    globalThis.forwardIsEsm, legacy.ok].join(',')
                """);
        try (var gen = new Generation()) {
            assertEquals("true,true,true,true", gen.load("main.mjs").getMember("modes").asString());
        }
    }

    @Test void inlineTypeImportsPreserveValueSideEffectsAndSpecifierPositions() throws Exception {
        write("effect.ts", "globalThis.calls = (globalThis.calls ?? 0) + 1\nexport type Flag = boolean\nexport const present = 1");
        write("imports.tsx", """
                import type { Missing } from './absent.ts'
                import { type Flag } from './effect.ts'
                export const view = <panel/>
                export const calls = globalThis.calls
                """);
        try (var gen = new Generation()) {
            assertEquals(1, gen.load("imports.tsx").getMember("calls").asInt());
        }
        write("imports.tsx", "const value = <panel/>\nimport { absent } from './effect.ts'");
        try (var gen = new Generation()) {
            var error = NekoModulePipelinePrepareTest.assertStaged(
                    assertThrows(IOException.class, () -> gen.load("imports.tsx")),
                    NekoModuleError.Stage.LINK, NekoModuleError.OWNER_RESOLUTION_CACHE);
            assertEquals(2, error.sourceLine(), error.detail());
            assertEquals(10, error.sourceColumn(), error.detail());
        }
    }

    @Test void recursiveGenericSchemasCheckOnlyDataAndReturnIndependentCopies() throws Exception {
        write("tree.ts", """
                import { Schema } from 'nekojs:types'
                interface Identified { id: string }
                interface Tree<T> extends Identified {
                    data: T
                    children?: Tree<T>[]
                    metadata?: [string, boolean, null]
                }
                export const tree = Schema.of<Tree<number>>()
                """);
        write("consumer.mjs", """
                import { tree } from './tree.ts'
                const item = JSON.parse('{"id":"leaf","data":7,"__proto__":{"value":1}}')
                const input = {id:"top", data:-2, metadata:["tag", true, null], children:[item, item]}
                const copy = tree.parse(input)
                item.data = 8
                let reads = 0
                const getter = {id:"bad", get data(){reads++; return 7}}
                const cycle = {id:"cycle", data:2}
                cycle.children = [cycle]
                let deep = {id:"deep", data:1}
                for (let i=0; i<90; i++) deep = {id:"deep", data:2, children:[deep]}
                const issue = obj => tree.safeParse(obj).issues[0]
                const field = value => issue({...input, ...value}).path
                let thrown
                try { tree.parse({id:"missing"}) } catch (error) {
                    thrown = [error.message.includes("NEKO-1036"), error.issues[0].kind]
                }
                export const result = [
                    Object.getPrototypeOf(copy) === null, copy.children[0] !== item, copy.children[1].data,
                    copy.children[0].__proto__.value, copy.data,
                    issue(getter).path, reads, issue(cycle).kind, issue(deep).kind,
                    field({children:[item, {id:'bad', data:'8'}]}), field({metadata:["tag", null, null]}),
                    field({children:undefined}), field({children:new Array(2)}), field({data:NaN}),
                    field({"dot.name":() => 1}), field({extra: new Date()}), ...thrown
                ].join('|')
                """);
        try (var gen = new Generation()) {
            assertEquals("true|true|7|1|-2|$.data|0|cycle|limit|$.children[1].data|$.metadata[1]|$.children|"
                            + "$.children|$.data|$[\"dot.name\"]|$.extra|true|required",
                    gen.load("consumer.mjs").getMember("result").asString());
        }
    }

    @Test void validatesDescriptorVersionEdgesAndFieldNamesBeforeReadingData() throws Exception {
        write("descriptors.mjs", """
                import { Schema } from 'nekojs:types'
                const descriptor = { version:1, root:0, nodes:[{kind:'number'}] }
                const compiled = Schema.fromDescriptor(descriptor)
                descriptor.nodes[0].kind = 'string'
                let reads = 0
                const accessor = { get version() { reads++; return 1 }, root:0, nodes:[{kind:'number'}] }
                const getterArray = [1]
                Object.defineProperty(getterArray, 0, { get() { reads++; return {kind:'number'} } })
                const broken = [null, {}, accessor, Object.create(descriptor), {...descriptor,nodes:getterArray},
                    {...descriptor,nodes:[{get kind(){ reads++; return 'string' }}]},
                    {...descriptor,nodes:[{kind:'object',fields:[{type:0,get name(){ reads++; return 'x' }}]}]},
                    {...descriptor,version:2}, {...descriptor,root:1},
                    {...descriptor,nodes:[{kind:'any'}]}, {...descriptor,nodes:[{kind:'array',item:2}]},
                    {...descriptor,nodes:[{kind:'enum',values:[]}]},
                    {...descriptor,nodes:[{kind:'nullable',item:0}]},
                    {...descriptor,nodes:[{kind:'variant',field:'tag',branches:[0,0]}]},
                    {...descriptor,nodes:[{kind:'variant',field:'tag',branches:[1,1]},
                        {kind:'object',fields:[{name:'tag',type:2}]},{kind:'enum',values:['x']}]},
                    {...descriptor,nodes:[{kind:'object',fields:[{name:'a',type:0},{name:'a',type:0}]}]}]
                export const result = compiled.safeParse(1).ok && !compiled.safeParse("str").ok &&
                  broken.every(data => {
                    try { Schema.fromDescriptor(data); return false }
                    catch (error) { return error.message.includes('NEKO-1035') }
                  }) && reads === 0
                """);
        try (var gen = new Generation()) {
            assertTrue(gen.load("descriptors.mjs").getMember("result").asBoolean());
        }
    }

    @Test void recursiveVariantsSelectOnlyTheMatchingBranchAndNeverInvokeTagAccessors() throws Exception {
        write("messages.ts", """
                import { Schema } from 'nekojs:types'
                type TextTag = 'text' | 'label'
                type Text = { kind: TextTag, text: string, next?: Message }
                type Count = { kind: 'count', n: number | null }
                type Message = Text | Count | null
                interface Batch { items: Message[] }
                export const batch = Schema.of<Batch>()
                """);
        write("messages-test.mjs", """
                import { batch } from './messages.ts'
                const inspect = value => batch.safeParse({items:[value]}).issues[0]
                const good = batch.parse({items:[{kind:'text',text:'hi',next:{kind:'count',n:null}},
                   {kind:'label',text:'ok'}, null]})
                let reads = 0
                const getter = { get kind() { reads++; return 'count' }, n:1 }
                export const outcome = [
                    good.items[0].next.n === null, good.items[1].text, good.items[2] === null,
                    inspect({kind:'text',text:'x',next:{kind:'count', n:"7"}}).path,
                    inspect({kind:'missing'}).path, inspect({}).kind,
                    inspect({kind:'count', n:undefined}).path, inspect(getter).path, reads
                ].join('|')
                """);
        try (var gen = new Generation()) {
            assertEquals("true|ok|true|$.items[0].next.n|$.items[0].kind|required|$.items[0].n|$.items[0].kind|0",
                    gen.load("messages-test.mjs").getMember("outcome").asString());
        }
    }

    @Test void schemaEnumFactsUseJsNumericConversionsWithoutExecutingInitializers() throws Exception {
        write("flags.ts", """
                import { Schema } from 'nekojs:types'
                enum Flags {
                    Read = 1 << 0, Write = 1 << 1, Both = Read | Flags.Write, Next,
                    Low = 0x100000001 & 1, High = -1 >>> 1, Inverse = ~Both, Ratio = 7 / 2,
                    Label = 'v' + 'alue', Alias = Label
                }
                const schema = Schema.of<Flags>()
                const values = [Flags.Read, Flags.Write, Flags.Both, Flags.Next, Flags.Low, Flags.High,
                    Flags.Inverse, Flags.Ratio, Flags.Label, Flags.Alias]
                export const result = JSON.stringify([values, values.every(v => schema.safeParse(v).ok),
                    schema.safeParse(16).ok, Object.hasOwn(Flags, "value")])
                """);
        try (var gen = new Generation()) {
            assertEquals("""
                    [[1,2,3,4,1,2147483647,-4,3.5,"value","value"],true,false,false]""",
                    gen.load("flags.ts").getMember("result").asString());
        }
    }

    @Test void recursiveSchemasCanCloseOverADifferentTypeArgument() throws Exception {
        write("chain.ts", """
                import {Schema} from 'nekojs:types'
                interface Chain<T, U> { value: T, next?: Chain<[U, number], U> }
                const schema = Schema.of<Chain<boolean, string>>()
                const leaf = {value:['ok', 2]}
                const valid = {value:true, next:{...leaf, next:leaf}}
                const bad = {value:true, next:{...leaf, next:{value:[1, 2]}}}
                export const result = [schema.safeParse(valid).ok, schema.safeParse(bad).issues[0].path].join('|')
                """);
        try (var gen = new Generation()) {
            assertEquals("true|$.next.next.value[0]", gen.load("chain.ts").getMember("result").asString());
        }
    }

    @Test void executesTypedModuleExtensionsAndIgnoresDeclarations() throws Exception {
        var policy = new com.tkisor.nekojs.core.ScriptFilePolicy(registry);
        for (String ext : List.of(".ts", ".mts", ".cts")) {
            assertFalse(policy.isSupportedScriptFile(Path.of("api.d" + ext)));
            assertFalse(policy.isSupportedScriptFile(Path.of("API.D" + ext.toUpperCase(java.util.Locale.ROOT))));
        }
        write("value.mts", "export const answer: number = 40");
        write("add.cts", "const n: number = 2; module.exports = {n}");
        write("entry.mts", """
                import { answer } from './value.mjs'
                import other from './add.cjs'
                export const result: number = answer + other.n
                """);
        try (var gen = new Generation()) {
            assertEquals(42, gen.load("entry.mts").getMember("result").asInt());
            assertEquals(2, gen.load("add.cts").getMember("n").asInt());
        }
    }

    @Test void developmentJsxSharesProductionFragmentAndPreservesKeysAndChildren() throws Exception {
        write("dev.mjs", """
                import { jsxDEV, Fragment } from 'nekojs/jsx-dev-runtime'
                import { Fragment as original } from 'nekojs/jsx-runtime'
                const child = jsxDEV('label', { text:'ready' }, 'k', false, {fileName:'x',lineNumber:1,columnNumber:2}, this)
                const node = jsxDEV(Fragment, { children: [child, child] }, undefined, true)
                export const result = node.type === original && node.children.length === 2 &&
                    child.key === 'k' && child.props.text === 'ready' && !('source' in child.props)
                """);
        try (var gen = new Generation()) {
            assertTrue(gen.load("dev.mjs").getMember("result").asBoolean());
        }
    }

    @Test void schemaUtilitiesTuplesAndUnionsValidateTheirEntireInputs() throws Exception {
        write("plans.ts", """
                import { Schema } from 'nekojs:types'
                type Pair<T> = Record<'a' | 'b', T>
                type Options = { id: number, mode?: string, extra: boolean }
                type Project<T> = { [K in keyof T]?: T[K] }
                const cases = [
                  [Schema.of<Pair<number>>(), {a:2,b:3}, {a:2}],
                  [Schema.of<Partial<Pair<number>>>(), {a:2}, {a:false}],
                  [Schema.of<Readonly<Required<Pick<Options, 'id'|'mode'>>>>(), {id:1,mode:'x'}, {id:1}],
                  [Schema.of<Omit<Options, 'extra'>>(), {id:1}, {id:'x'}],
                  [Schema.of<Project<Options>>(), {}, {extra:'x'}],
                  [Schema.of<Record<string,number>>(), {x:1, y:2}, {x:1, y:false}],
                  [Schema.of<{[key:string]:string}>(), {x:'ok'}, {x:42}],
                  [Schema.of<[number, string?]>(), [1], [1, 2]],
                  [Schema.of<[id:number, label?:string, ...flags:boolean[]]>(), [2,'x',false,true], [1,'a',2]],
                  [Schema.of<number | string | null>(), 'yes', true],
                  [Schema.of<`ore:${'iron'|'copper'}:${1|2}`>(), 'ore:iron:2', 'ore:tin:2'],
                  [Schema.of<Record<`id${1|2}`, string>>(), {id1:'a',id2:'b'}, {id1:'a'}],
                  [Schema.of<number | string | null>(), null, {}],
                  [Schema.of<{x:number} | {y:string}>(), {y:'ok'}, {x:false,y:5}],
                  [Schema.of<{tag:'a',n:number} | {tag:'a',s:string}>(), {tag:'a',s:'test'}, {tag:'a'}],
                  [Schema.of<number[] | {x:number}>(), [1,2], [1,'bad']]
                ]
                export const result = cases.map(([s, good, bad], i) =>
                  s.safeParse(good).ok && !s.safeParse(bad).ok ? '' : '#' + i).join('')
                """);
        try (var gen = new Generation()) {
            assertEquals("", gen.load("plans.ts").getMember("result").asString());
        }
    }

    @Test void recursiveUntaggedSchemasRejectAccessorsCyclesAndInvalidPlans() throws Exception {
        write("dynamic.ts", """
                import { Schema } from 'nekojs:types'
                type Tree = number | { children: Tree[] }
                const schema = Schema.of<Tree>()
                const item = { children: [1, {children:[]}] }
                const copy = schema.parse(item)
                const cycle = {children:[]}
                cycle.children.push(cycle)
                let reads = 0
                const getter = {get children(){ reads++; return [] }}
                const nested = Schema.of<Record<string,number | string>>()
                const isInvalid = nodes => {
                  try { Schema.fromDescriptor({version:1,root:0,nodes}); return false }
                  catch (error) { return error.message.includes('NEKO-1035') }
                }
                export const ok = copy !== item && copy.children[1] !== item.children[1] &&
                  !schema.safeParse(getter).ok && reads === 0 && schema.safeParse(cycle).issues[0].kind === 'cycle' &&
                  !nested.safeParse({['__proto__']:false}).ok && !nested.safeParse(new Date()).ok &&
                  isInvalid([{kind:'union',branches:[0]}]) && isInvalid([{kind:'union',branches:[]}]) &&
                  isInvalid([{kind:'tuple',items:[],required:1}]) && isInvalid([{kind:'tuple',items:[],rest:1}]) &&
                  isInvalid([{kind:'object',fields:[],index:1}])
                """);
        try (var gen = new Generation()) {
            assertTrue(gen.load("dynamic.ts").getMember("ok").asBoolean());
        }
    }

    @Test void pythonModulesUseRegisteredFrontendsAndShareValuesAcrossLanguages() throws Exception {
        write("stdlib.py", """
                from typing import List, TYPE_CHECKING, cast
                from itertools import count, islice, accumulate, chain, repeat, pairwise
                from statistics import mean, median, mode
                import math
                import json
                data: List[int] = list(islice(count(1, 2), 4))
                samples = list(accumulate(data))
                total = sum(chain(data, repeat(2, 2)))
                pairs = list(pairwise(data))
                root = math.isqrt(10**40)
                exact = math.factorial(20) == 2432902008176640000
                check = math.gcd(12, 30) == 6 and math.lcm(12, 30) == 60
                encoded = json.dumps({"values": data, "valid": True})
                decoded = json.loads(encoded)
                wide = json.loads(json.dumps(9007199254740993))
                assert wide == 9007199254740993
                assert json.loads('{"__proto__":7}')["__proto__"] == 7
                checked = cast(int, decoded["values"][2])
                average = mean(samples)
                middle = median(data)
                frequent = mode([4, 8, 4, 8])
                error = False
                try:
                    math.sqrt(-1)
                except ValueError:
                    error = True
                result = [samples, total, pairs, exact, check, checked, average, middle, frequent, error, TYPE_CHECKING]
                """);
        write("consume.mts", """
                import { result, root, encoded } from './stdlib.py'
                import { isqrt } from 'python:math'
                export const summary = JSON.stringify(result)
                export const integer = root === 10n ** 20n && isqrt(81) === 9
                export const text = encoded
                """);
        try (var gen = new Generation()) {
            var module = gen.load("consume.mts");
            assertEquals("[[1,4,9,16],20,[[1,3],[3,5],[5,7]],true,true,5,7.5,4,4,true,false]",
                    module.getMember("summary").asString());
            assertTrue(module.getMember("integer").asBoolean());
            assertEquals("{\"values\": [1, 3, 5, 7], \"valid\": true}", module.getMember("text").asString());
        }
    }

    @Test void registeredPythonNamespaceSupportsPluginsAndExplicitRelativeImports() throws Exception {
        var extension = ScriptModule.builder("python:units/length")
                .source("length.ts", "export const scale: number = 6")
                .frontend("nekojs:typescript").build();
        write("local.py", "factor = 7");
        write("custom.py", """
                from units.length import scale
                from .local import factor
                answer = scale * factor
                """);
        try (var owner = withModules(extension); var gen = new Generation(owner, config)) {
            assertEquals(42, gen.load("custom.py").getMember("answer").asInt());
        }
    }

    @Test void pythonCoroutinesCanAwaitTheGenerationTimerQueueAndGatherResults() throws Exception {
        write("tasks.py", """
                import asyncio
                async def task(value):
                    return await asyncio.sleep(0.001, value)
                async def run():
                    results = await asyncio.gather(task(1), task(41))
                    return sum(results)
                """);
        var entry = write("combined.mts", """
                import {run} from './tasks.py'
                export const result: number = await run()
                """);
        try (var gen = new Generation()) {
            var pending = gen.host.loadEntryAsync(entry.toString());
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!pending.isDone() && System.nanoTime() < deadline) {
                gen.runtime.flushReadyTimers();
                gen.context.eval("js", "0");
                Thread.sleep(1L);
            }
            var value = (Value) pending.get(1, TimeUnit.SECONDS);
            assertEquals(42, value.getMember("result").asInt());
        }
    }
}
