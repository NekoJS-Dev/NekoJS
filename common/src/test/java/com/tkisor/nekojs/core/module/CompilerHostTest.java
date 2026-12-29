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
}
