package com.tkisor.nekojs.core.module;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.compiler.ScriptCompileResult;
import com.tkisor.nekojs.core.compiler.ScriptCompilerRegistry;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.error.DefaultErrorTracker;
import com.tkisor.nekojs.core.error.SourceMapRegistry;
import com.tkisor.nekojs.core.fs.NekoJSFileSystem;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.fs.SandboxPolicy;
import com.tkisor.nekojs.core.module.esm.NekoEsmLinkException;
import com.tkisor.nekojs.core.node.NekoNodeModuleInstaller;
import com.tkisor.nekojs.core.plugin.NekoCommonBuiltinPlugin;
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
import java.lang.reflect.Constructor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import com.tkisor.nekojs.api.ui.InspectorSnapshots;
import com.tkisor.nekojs.api.ui.ResourceStatus;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Checks runtime values, exports and module identity across mixed TS, JSX, TSX and JavaScript
/// imports. Errors must point to the original source, not the generated JavaScript.
class NekoTypeScriptJsxRuntimeTest {

    @TempDir
    Path gameDir;

    private NekoJSPaths paths;
    private ScriptCompilerRegistry compilers;
    private NekoModulePipelineCache cache;
    private Context context;
    private NekoScriptModuleLoaderHost host;
    private SandboxConfig config;

    @BeforeEach
    void setUp() throws Exception {
        TestPlatformInit.ensureInitialized();
        paths = pathsFor(gameDir);
        Files.createDirectories(paths.serverScripts().resolve("src"));
        boot(SandboxConfig.defaultConfig());
    }

    private void boot(SandboxConfig sandboxConfig) throws Exception {
        if (context != null) {
            context.close();
        }
        config = sandboxConfig;
        compilers = ScriptCompilerRegistry.createRuntimeRegistry();
        new NekoCommonBuiltinPlugin().registerScriptCompilers(compilers);
        cache = new NekoModulePipelineCache(
                new NekoModulePipeline(compilers, config),
                new SourceMapRegistry(paths.root()), new NekoEsmVirtualModuleRegistry(paths.root()),
                NekoTrustContext.local());
        IOAccess ioAccess = IOAccess.newBuilder()
                .fileSystem(new NekoJSFileSystem(paths.root(), new SandboxPolicy(config, paths), paths, cache))
                .build();
        context = Context.newBuilder("js").allowAllAccess(true).allowIO(ioAccess).build();
        NekoNodeModuleInstaller.install(context, ScriptType.TEST, paths,
                new DefaultErrorTracker(paths, config), config, cache);
        host = (NekoScriptModuleLoaderHost) context.getBindings("js")
                .getMember("__nekoScriptModuleLoaderHost").asHostObject();
    }

    @AfterEach
    void tearDown() {
        if (context != null) {
            context.close();
        }
    }

    private Path write(String name, String source) throws IOException {
        Path file = paths.serverScripts().resolve("src/" + name);
        Files.writeString(file, source);
        return file;
    }

    // ---- Erasure preserves runtime values, control flow and export shape ----

    @Test
    void labelFontReachesMeasurementAndProfileResizeWithoutGuestRerender() throws Exception {
        write("font.tsx", """
                import { UI } from 'nekojs/jsx-runtime';
                const measurements = [];
                let renders = 0;
                let creates = 0;
                let commits = 0;
                const host = {
                    isOwnerThread: () => true,
                    enqueue: () => false,
                    supportsPrimitive: () => true,
                    measureText: (text, size, maximumWidth, font) => {
                        measurements.push({ text, size, maximumWidth, font });
                        return { width: font === 'demo:wide.json.json' ? 20 : 6, height: 9 };
                    },
                    layout: () => {},
                    reportDiagnostic: () => {},
                    begin: () => ({
                        create: () => ++creates,
                        update: () => {}, order: () => {}, remove: () => {},
                        commit: () => { commits++; }, rollback: () => {}
                    })
                };
                const root = UI.createRoot(() => {
                    renders++;
                    return UI.element('label', { id: 'font-label', text: 'WW', width: 'auto', height: 'auto',
                        font: { base: 'demo:narrow.json', profiles: { 4: 'demo:wide.json.json' } } });
                }, host, { id: 'font-root', viewport: { width: 320, height: 180 } });
                export const before = root.layout();
                root.resize({ width: 640, height: 360 });
                export const after = root.layout();
                export const measured = measurements;
                export const state = { renders, creates, commits };
                root.close();
                """);
        Value proof = asValue(host.loadEntry("./server_scripts/src/font.tsx"));
        Value before = proof.getMember("before").getMember("nodes").getArrayElement(0);
        Value after = proof.getMember("after").getMember("nodes").getArrayElement(0);
        assertEquals("demo:narrow.json", before.getMember("style").getMember("font").asString());
        assertEquals(6, before.getMember("rect").getMember("width").asInt());
        assertEquals("demo:wide.json.json", after.getMember("style").getMember("font").asString());
        assertEquals(20, after.getMember("rect").getMember("width").asInt());
        assertEquals("demo:narrow.json", proof.getMember("measured").getArrayElement(0).getMember("font").asString());
        assertEquals("demo:wide.json.json", proof.getMember("measured").getArrayElement(1).getMember("font").asString());
        assertEquals(1, proof.getMember("state").getMember("renders").asInt());
        assertEquals(1, proof.getMember("state").getMember("creates").asInt());
        assertEquals(1, proof.getMember("state").getMember("commits").asInt());
        var snapshot = InspectorSnapshots.read("font-root", "fake-host", proof.getMember("after"));
        ArrayList<String> resolvedFonts = new ArrayList<>();
        var decorated = InspectorSnapshots.decorate(snapshot, Set.of(),
                id -> { throw new AssertionError("The font id must not enter texture resolution"); },
                id -> {
                    resolvedFonts.add(id);
                    return ResourceStatus.resolved(id, "demo:font/wide.json");
                }, List.of(), null);
        assertEquals(List.of("demo:wide.json.json"), resolvedFonts);
        assertEquals("demo:wide.json.json", decorated.nodes().getFirst().resources().getFirst().id());
        assertEquals("demo:font/wide.json", decorated.nodes().getFirst().resources().getFirst().resolvedPath());
        var legacy = InspectorSnapshots.decorate(snapshot, Set.of(),
                id -> { throw new AssertionError("The legacy overload must not resolve fonts as textures"); },
                List.of(), null);
        assertTrue(legacy.nodes().getFirst().resources().isEmpty());
    }

    @Test
    void defaultLabelsKeepThreeArgumentMeasurementHostsCompatible() throws Exception {
        write("default-font.ts", """
                import { UI } from 'nekojs/jsx-runtime';
                const arities = [];
                const host = {
                    isOwnerThread: () => true, enqueue: () => false, supportsPrimitive: () => true,
                    layout: () => {}, reportDiagnostic: () => {},
                    measureText: function(text, size, maximumWidth) {
                        arities.push(arguments.length);
                        return { width: 6, height: 9 };
                    },
                    begin: () => ({ create: () => 1, update: () => {}, order: () => {}, remove: () => {},
                        commit: () => {}, rollback: () => {} })
                };
                const root = UI.createRoot(() => UI.element('label', { text: 'WW', width: 'auto' }), host,
                    { id: 'default-font', viewport: { width: 320, height: 180 } });
                root.resize({ width: 480, height: 240 });
                export const observed = arities;
                export const width = root.layout().nodes[0].rect.width;
                root.close();
                """);
        Value proof = asValue(host.loadEntry("./server_scripts/src/default-font.ts"));
        assertEquals(2, proof.getMember("observed").getArraySize());
        assertEquals(3, proof.getMember("observed").getArrayElement(0).asInt());
        assertEquals(3, proof.getMember("observed").getArrayElement(1).asInt());
        assertEquals(6, proof.getMember("width").asInt());
    }

    @Test
    void preserveWhitespaceLabelsForwardFiveArgumentMeasurementToHost() throws Exception {
        write("preserve-whitespace.ts", """
                import { UI } from 'nekojs/jsx-runtime';
                const calls = [];
                const host = {
                    isOwnerThread: () => true, enqueue: () => false, supportsPrimitive: () => true,
                    layout: () => {}, reportDiagnostic: () => {},
                    measureText: function(text, size, maximumWidth, font, preserveWhitespace) {
                        calls.push({ argc: arguments.length, font, preserveWhitespace });
                        return { width: 12, height: 27 };
                    },
                    begin: () => ({ create: () => 1, update: () => {}, order: () => {}, remove: () => {},
                        commit: () => {}, rollback: () => {} })
                };
                const root = UI.createRoot(() => UI.element('label', {
                    text: '  a\\n\\nb', width: 'auto', preserveWhitespace: true
                }), host, { id: 'preserve-ws', viewport: { width: 320, height: 180 } });
                export const observed = calls;
                root.close();
                """);
        Value proof = asValue(host.loadEntry("./server_scripts/src/preserve-whitespace.ts"));
        assertTrue(proof.getMember("observed").getArraySize() >= 1);
        Value first = proof.getMember("observed").getArrayElement(0);
        assertEquals(5, first.getMember("argc").asInt());
        assertTrue(first.getMember("font").isNull());
        assertTrue(first.getMember("preserveWhitespace").asBoolean());
    }

    @Test
    void malformedResponsiveFontsFailWithRootDiagnosticsBeforeHostCreation() throws Exception {
        write("invalid-font.ts", """
                import { UI } from 'nekojs/jsx-runtime';
                export const failures = [];
                const invalidFonts = [42, { profiles: { 7: 'demo:custom' } }, { base: 'demo:custom', profiles: { 2: 7 } }];
                for (const font of invalidFonts) {
                    let creates = 0;
                    let commits = 0;
                    const diagnostics = [];
                    const host = {
                        isOwnerThread: () => true, enqueue: () => false, supportsPrimitive: () => true,
                        layout: () => {}, reportDiagnostic: diagnostic => diagnostics.push(diagnostic),
                        measureText: () => ({ width: 6, height: 9 }),
                        begin: () => ({ create: () => ++creates, update: () => {}, order: () => {}, remove: () => {},
                            commit: () => commits++, rollback: () => {} })
                    };
                    let rejected = false;
                    try {
                        const root = UI.createRoot(() => UI.element('label', { text: 'WW', font }), host,
                            { id: 'invalid-font', viewport: { width: 320, height: 180 } });
                        root.close();
                    } catch (error) { rejected = true; }
                    failures.push({ rejected, creates, commits, diagnostics });
                }
                """);
        Value proof = asValue(host.loadEntry("./server_scripts/src/invalid-font.ts"));
        Value failures = proof.getMember("failures");
        assertEquals(3, failures.getArraySize());
        for (long index = 0; index < failures.getArraySize(); index++) {
            Value failure = failures.getArrayElement(index);
            assertTrue(failure.getMember("rejected").asBoolean());
            assertEquals(0, failure.getMember("creates").asInt());
            assertEquals(0, failure.getMember("commits").asInt());
            Value diagnostic = failure.getMember("diagnostics").getArrayElement(0);
            assertEquals("layout", diagnostic.getMember("phase").asString());
            assertEquals("invalid-font", diagnostic.getMember("rootId").asString());
        }
    }

    @Test
    void typeErasurePreservesRuntimeValuesControlFlowAndExportShape() throws Exception {
        write("erasure.ts", "interface Named { name: string }\n"
                + "type Count = number;\n"
                + "class Box { private inner: number = 1; constructor(public label: string) { } }\n"
                + "enum Mode { Off = 0, Half = 0.5, On = 1 }\n"
                + "const order: string[] = [];\n"
                + "order.push('start');\n"
                + "let score: Count = 0;\n"
                + "for (let i: number = 0; i < 3; i++) { score += i; }\n"
                + "const maybe: string | null = score > 2 ? 'big' : null;\n"
                + "if (maybe) { order.push(maybe); } else { order.push('small'); }\n"
                + "const box: Box = new Box('boxed');\n"
                + "const boxed: Named = { name: box.label } as Named;\n"
                + "export const flow = order.join('|');\n"
                + "export const sum: Count = score;\n"
                + "export const mode = Mode.Half;\n"
                + "export const label = boxed.name;\n"
                + "export const shape = Object.keys({ a: 1, b: 2 }).join(',');\n");

        Value exports = asValue(host.loadEntry("./server_scripts/src/erasure.ts"));

        assertEquals("start|big", exports.getMember("flow").asString(),
                "erased control flow must run unchanged");
        assertEquals(3, exports.getMember("sum").asInt(), "erased arithmetic must run unchanged");
        assertEquals(0.5, exports.getMember("mode").asDouble(), "enum runtime values must survive erasure");
        assertEquals("boxed", exports.getMember("label").asString(),
                "parameter properties must still assign runtime fields");
        assertEquals("a,b", exports.getMember("shape").asString());
    }

    @Test
    void tsxAndJsxLeaveTheSameExportShape() throws Exception {
        write("shape.tsx", "interface Item { id: string }\n"
                + "const item: Item = { id: 'x' };\n"
                + "export const view = <div id={item.id}>{item.id}</div>;\n"
                + "export const count: number = 2;\n");
        Value tsx = asValue(host.loadEntry("./server_scripts/src/shape.tsx"));
        assertEquals(2, tsx.getMember("count").asInt());
        assertEquals("div", tsx.getMember("view").getMember("tag").asString());

        write("shape.jsx", "const item = { id: 'x' };\n"
                + "export const view = <div id={item.id}>{item.id}</div>;\n"
                + "export const count = 2;\n");
        Value jsx = asValue(host.loadEntry("./server_scripts/src/shape.jsx"));
        assertEquals(2, jsx.getMember("count").asInt());
        assertEquals("div", jsx.getMember("view").getMember("tag").asString());
    }

    // ---- JSX/TSX element, fragment and automatic runtime ----

    @Test
    void classicRuntimeLowersElementsFragmentsAndChildren() throws Exception {
        write("classic.tsx", "const items: string[] = ['a', 'b'];\n"
                + "export const list = <ul class=\"list\">\n"
                + "  <li>{(1 + 1)}</li>\n"
                + "  {items.map((item: string) => <li>{item}</li>)}\n"
                + "</ul>;\n"
                + "export const fragment = <></>;\n");

        Value exports = asValue(host.loadEntry("./server_scripts/src/classic.tsx"));

        Value list = exports.getMember("list");
        assertEquals("ul", list.getMember("tag").asString());
        assertEquals("list", list.getMember("props").getMember("class").asString());
        // Classic runtime passes children as positional arguments and the factory flattens arrays,
        // so the literal <li> plus the two mapped <li> elements all arrive as element children.
        assertEquals(3, list.getMember("children").getArraySize(),
                "element and mapped children must both be present: " + list.getMember("children"));
        assertEquals(2, list.getMember("children").getArrayElement(0).getMember("props").getMember("children").asInt());
        assertEquals("a", list.getMember("children").getArrayElement(1).getMember("props").getMember("children").asString());
        assertEquals("b", list.getMember("children").getArrayElement(2).getMember("props").getMember("children").asString());
        Value fragment = exports.getMember("fragment");
        assertEquals(0, fragment.getMember("children").getArraySize(), "empty fragment must lower with no children");
    }

    @Test
    void automaticRuntimeProducesJsxCallsAndFragmentIdentity() throws Exception {
        boot(new SandboxConfig(false, false, false, false, true, true, true, true,
                SandboxConfig.PACK_SYNC_OFF, false, false));
        write("auto.tsx", "const items: string[] = ['a', 'b'];\n"
                + "export const single = <div id=\"x\">hi</div>;\n"
                + "export const multi = <ul>{items.map((item: string) => <li key={item}>{item}</li>)}</ul>;\n"
                + "export const frag = <></>;\n");

        Value exports = asValue(host.loadEntry("./server_scripts/src/auto.tsx"));

        Value single = exports.getMember("single");
        assertEquals("div", single.getMember("type").asString(), "automatic runtime must keep the element type");
        assertEquals("x", single.getMember("props").getMember("id").asString());
        assertEquals("hi", single.getMember("props").getMember("children").asString());

        Value multi = exports.getMember("multi");
        assertEquals(2, multi.getMember("props").getMember("children").getArraySize(),
                "automatic runtime keeps the mapped children array in props.children without flattening");
        Value first = multi.getMember("props").getMember("children").getArrayElement(0);
        assertEquals("a", first.getMember("key").asString(), "key must be a separate automatic-runtime argument");
        assertEquals("a", first.getMember("children").getArrayElement(0).asString());

        Value fragment = exports.getMember("frag");
        assertEquals("Symbol(nekojs.jsx.fragment)", String.valueOf(fragment.getMember("type")),
                "automatic fragment must use the Fragment identity");
    }

    @Test
    void emptyStoreSupportsReactiveReadsAndWritesOfDynamicKeys() throws Exception {
        boot(new SandboxConfig(false, false, false, false, true, true, true, true,
                SandboxConfig.PACK_SYNC_OFF, false, false));
        write("store.tsx", """
                import { UI } from 'nekojs/jsx-runtime';
                const state = UI.createStore<Record<string, unknown>>({});
                const previous = UI.createStore({x: 0});
                const renders = [];
                const host = {
                    isOwnerThread: () => true, enqueue: () => false, supportsPrimitive: () => true,
                    measureText: text => ({ width: text.length * 6, height: 9 }),
                    reportDiagnostic() {}, layout() {},
                    begin: () => ({
                        create: () => ({}), update() {}, order() {}, remove() {}, commit() {}, rollback() {}
                    })
                };
                const root = UI.createRoot(() => {
                    renders.push(String(state.get('fresh')));
                    return <row />;
                }, host);
                state.set('x', 12);
                state.set('fresh', 7);
                state.update('n', n => n === undefined ? 1 : 0);
                previous.set('x', 12);
                export const proof = [state.get('x'), previous.get('x'), state.snapshot().n, renders.join(',')];
                root.close();
                """);
        Value result = asValue(host.loadEntry("./server_scripts/src/store.tsx")).getMember("proof");
        assertEquals(12, result.getArrayElement(0).asInt());
        assertEquals(12, result.getArrayElement(1).asInt());
        assertEquals(1, result.getArrayElement(2).asInt());
        assertEquals("undefined,7", result.getArrayElement(3).asString());
    }

    @Test
    void automaticRuntimeCommitsOptionalAndNestedChildrenInOrder() throws Exception {
        boot(new SandboxConfig(false, false, false, false, true, true, true, true,
                SandboxConfig.PACK_SYNC_OFF, false, false));
        write("children.tsx", """
                import { UI } from 'nekojs/jsx-runtime';
                let commits = 0, tree, phase;
                const host = {
                    isOwnerThread: () => true, enqueue: () => false, supportsPrimitive: () => true,
                    measureText: text => ({ width: text.length * 6, height: 9 }),
                    reportDiagnostic: diagnostic => { phase = diagnostic.phase; },
                    layout: nodes => { tree = nodes; },
                    begin: () => ({
                        create: () => ({}), update() {}, order() {}, remove() {},
                        commit() { commits++; }, rollback() {}
                    })
                };
                const root = UI.createRoot(() => <>
                    <column>{undefined}</column>
                    <label>A{false}</label>
                    <button>A{null}</button>
                    <label>A{['B', [undefined, false, true, 0]]}</label>
                    {UI.element('column', { children: undefined })}
                </>, host);
                export const nodes = tree;
                function failure(action) {
                    try { action(); } catch (error) { return error.message; }
                    return '';
                }
                const cycle = [];
                cycle.push(cycle);
                export const invalid = failure(() => UI.createRoot(() => <label>A<row /></label>, host));
                export const result = { commits, phase };
                export const cycleError = failure(() => UI.element('column', { children: cycle }));
                export const propError = failure(() => UI.element('row', { gap: undefined }));
                root.close();
                """);
        Value proof = asValue(host.loadEntry("./server_scripts/src/children.tsx"));
        Value nodes = proof.getMember("nodes");
        assertEquals(5, nodes.getArraySize());
        List<String> types = List.of("column", "label", "button", "label", "column");
        for (int index = 0; index < types.size(); index++) {
            Value node = nodes.getArrayElement(index);
            assertEquals(types.get(index), node.getMember("type").asString());
            assertEquals(0, node.getMember("children").getArraySize());
        }
        assertEquals("A", nodes.getArrayElement(1).getMember("props").getMember("text").asString());
        assertEquals("A", nodes.getArrayElement(2).getMember("props").getMember("text").asString());
        assertEquals("AB0", nodes.getArrayElement(3).getMember("props").getMember("text").asString());
        assertEquals(1, proof.getMember("result").getMember("commits").asInt());
        assertEquals("layout", proof.getMember("result").getMember("phase").asString());
        assertEquals("label children must be text", proof.getMember("invalid").asString());
        assertEquals("VNode props cannot contain cycles", proof.getMember("cycleError").asString());
        assertEquals("VNode values must be script data or callbacks", proof.getMember("propError").asString());
    }

    // ---- Execution-time errors map back to authored TS/JSX/TSX positions ----

    @Test
    void runtimeFailureInTranspiledModuleReportsAuthoredLineAndIdentity() throws Exception {
        write("boom.tsx", "const label: string = 'boom';\n"
                + "const view: unknown = <div>\n"
                + "  <span>{label}</span>\n"
                + "</div>;\n"
                + "throw new Error('tsx-runtime-boom');\n");

        IOException failure = assertThrows(IOException.class,
                () -> host.loadEntry("./server_scripts/src/boom.tsx"));

        NekoModuleError staged = NekoModulePipelinePrepareTest.assertStaged(
                failure, NekoModuleError.Stage.EXECUTE, NekoModuleError.OWNER_EXECUTION);
        assertTrue(staged.getMessage().contains("tsx-runtime-boom"), String.valueOf(staged));
        assertEquals("server_scripts/src/boom.tsx", staged.sourcePath().replace('\\', '/'));
        assertEquals("server_scripts/src/boom.tsx", staged.moduleId().replace('\\', '/'),
                "the failing module identity must stay the authored module");
        assertEquals(5, staged.sourceLine(), staged.detail());
        assertTrue(staged.sourceColumn() > 0, staged.detail());
        assertNotNull(staged.getCause(), "the guest cause must remain available");
    }

    @Test
    void invalidBindingFailsAtTheOriginalTokenDuringPreparation() throws Exception {
        for (String extension : List.of("jsx", "tsx")) {
            String type = extension.equals("tsx") ? ": unknown" : "";
            Path file = write("lowered." + extension, "const view" + type + " = <div>\n"
                    + "  <span>a</span>\n</div>;\nconst } = boom;\n");
            var failure = assertThrows(IOException.class, () -> cache.prepare(file));
            var staged = NekoModulePipelinePrepareTest.assertStaged(
                    failure, NekoModuleError.Stage.PREPARE, NekoModuleError.OWNER_PREPARATION);
            assertEquals(4, staged.sourceLine(), staged.detail());
            assertEquals(7, staged.sourceColumn(), staged.detail());
            assertInstanceOf(com.tkisor.nekojs.api.compiler.NekoCompileException.class, staged.getCause());
        }
    }

    @Test
    void executorStillMapsInvalidJavascriptFromAPlugin() throws Exception {
        boot(new SandboxConfig(false, false, false, false, true, true, false, true, SandboxConfig.PACK_SYNC_OFF,
                false, false, Map.of(".tsx", new SandboxConfig.LanguagePipeline("example:tsx", null, null))));
        var semantics = compilers.capture(".tsx", "nekojs:tsx").frontend().semantics();
        compilers.registerFrontend("example:tsx", "1", "tsx", Set.of(".tsx"), (path, source, options) -> {
            String map = com.tkisor.nekojs.core.compiler.NekoSourceMapBuilder.fromLineMappings(
                    path.toString(), source, List.of(new int[]{0, 0}, new int[]{1, 3, 6}), 2);
            return new ScriptCompileResult("const view = null;\nconst } = boom;", map);
        }, semantics);
        Path file = write("lowered.tsx", "const view = <div>\n  <span>a</span>\n</div>;\nconst a = boom;\n");
        assertEquals("tsx", cache.prepare(file).languageId());
        var failure = assertThrows(IOException.class, () -> host.loadEntry("./server_scripts/src/lowered.tsx"));
        var staged = NekoModulePipelinePrepareTest.assertStaged(
                failure, NekoModuleError.Stage.PREPARE, NekoModuleError.OWNER_PREPARATION);
        assertEquals("server_scripts/src/lowered.tsx", staged.sourcePath().replace('\\', '/'));
        assertEquals(4, staged.sourceLine(), staged.detail());
        assertTrue(staged.sourceColumn() > 0, staged.detail());
        assertInstanceOf(NekoEsmLinkException.class, staged.getCause());
    }

    @Test
    void cjsRuntimeFailureReportsAuthoredLineNotGeneratedWrapperLine() throws Exception {
        write("wrapped.tsx", "const label: string = 'wrapped';\n"
                + "const view: unknown = <div>{label}</div>;\n"
                + "throw new Error('wrapped-boom');\n");

        IOException failure = assertThrows(IOException.class,
                () -> host.loadEntry("./server_scripts/src/wrapped.tsx"));

        NekoModuleError staged = NekoModulePipelinePrepareTest.assertStaged(
                failure, NekoModuleError.Stage.EXECUTE, NekoModuleError.OWNER_EXECUTION);
        assertEquals(3, staged.sourceLine(),
                "a CommonJS wrapper must not shift the reported authored line: " + staged.detail());
        assertTrue(staged.sourceColumn() > 0, staged.detail());
    }

    // ---- Mixed TS/JSX/TSX and JS/CJS/ESM imports stay traceable ----

    @Test
    void mixedImportsResolveAndPreserveModuleIdentity() throws Exception {
        write("mixed-child.tsx", "export const payload: string = 'from-tsx';\n"
                + "export default 'tsx-default';\n");
        write("mixed-entry.ts", "import fallback, { payload } from './mixed-child.tsx';\n"
                + "export const seen: string = payload;\n"
                + "export const fallbackSeen: string = fallback;\n");
        Value fromTs = asValue(host.loadEntry("./server_scripts/src/mixed-entry.ts"));
        assertEquals("from-tsx", fromTs.getMember("seen").asString());
        assertEquals("tsx-default", fromTs.getMember("fallbackSeen").asString());

        write("mixed-child.ts", "export const value: number = 7;\n");
        write("mixed-entry.mjs", "import { value } from './mixed-child.ts';\nexport const seen = value;\n");
        Value fromMjs = asValue(host.loadEntry("./server_scripts/src/mixed-entry.mjs"));
        assertEquals(7, fromMjs.getMember("seen").asInt());

        write("mixed-child.mjs", "export const tag = 'esm';\n");
        write("mixed-entry.tsx", "import { tag } from './mixed-child.mjs';\n"
                + "export const view = <span>{tag}</span>;\n"
                + "export const label: string = tag;\n");
        Value fromTsx = asValue(host.loadEntry("./server_scripts/src/mixed-entry.tsx"));
        assertEquals("esm", fromTsx.getMember("label").asString());
        assertEquals("esm", fromTsx.getMember("view").getMember("props").getMember("children").asString());
    }

    @Test
    void linkFailureAcrossMixedImportIsAttributedToTheAuthoredImportingModule() throws Exception {
        write("mixed-link-child.tsx", "export const real: number = 1;\n");
        write("mixed-link-entry.mjs", "import { ghost } from './mixed-link-child.tsx';\n"
                + "export const value = ghost;\n");

        IOException failure = assertThrows(IOException.class,
                () -> host.loadEntry("./server_scripts/src/mixed-link-entry.mjs"));

        NekoModuleError staged = NekoModulePipelinePrepareTest.assertStaged(
                failure, NekoModuleError.Stage.LINK, NekoModuleError.OWNER_RESOLUTION_CACHE);
        assertTrue(String.valueOf(staged.getMessage()).contains("ghost"), String.valueOf(staged));
        assertTrue(staged.sourcePath().replace('\\', '/').endsWith("mixed-link-entry.mjs"), staged.detail());
    }

    @Test
    void crossImportRuntimeFailureInTranspiledChildKeepsChildAuthoredIdentity() throws Exception {
        write("mixed-boom-child.tsx", "const label: string = 'child';\n"
                + "const view: unknown = <div>{label}</div>;\n"
                + "throw new Error('mixed-child-boom');\n");
        write("mixed-boom-outer.ts", "import './mixed-boom-child.tsx';\n"
                + "export const after: number = 1;\n");

        IOException failure = assertThrows(IOException.class,
                () -> host.loadEntry("./server_scripts/src/mixed-boom-outer.ts"));

        NekoModuleError staged = NekoModulePipelinePrepareTest.assertStaged(
                failure, NekoModuleError.Stage.EXECUTE, NekoModuleError.OWNER_EXECUTION);
        assertTrue(String.valueOf(staged.getMessage()).contains("mixed-child-boom"), String.valueOf(staged));
        assertEquals("server_scripts/src/mixed-boom-child.tsx", staged.sourcePath().replace('\\', '/'),
                "a nested transpiled failure must name the failing child, not the synthetic interop module: "
                        + staged.detail());
        assertEquals("server_scripts/src/mixed-boom-child.tsx", staged.moduleId().replace('\\', '/'));
        // The host picks the guest stack frame that resolves to an authored position, so this reports the
        // child's real throw line 3. The failure still belongs to the child, not to the synthetic interop
        // module.
        assertEquals(3, staged.sourceLine(),
                "the interop-wrapped child failure must report the child's authored throw line: " + staged.detail());
        assertTrue(staged.sourceColumn() > 0, staged.detail());
        assertInstanceOf(PolyglotException.class, staged.getCause());
    }

    @Test
    void dynamicImportOfTsModuleMapsItsRuntimeFailureToTheChild() throws Exception {
        write("dynamic-boom-child.ts", "const label: string = 'dyn';\n"
                + "throw new Error('dynamic-child-boom');\n");
        write("dynamic-boom-entry.ts", "const mod = await import('./dynamic-boom-child.ts');\n"
                + "export const seen: string = mod.label;\n");

        ExecutionException failure = assertThrows(ExecutionException.class,
                () -> host.loadEntryAsync("./server_scripts/src/dynamic-boom-entry.ts").get(10, TimeUnit.SECONDS));

        NekoModuleError staged = NekoModulePipelinePrepareTest.assertStaged(
                failure, NekoModuleError.Stage.EXECUTE, NekoModuleError.OWNER_EXECUTION);
        assertTrue(String.valueOf(staged.getMessage()).contains("dynamic-child-boom"), String.valueOf(staged));
        assertEquals("server_scripts/src/dynamic-boom-child.ts", staged.sourcePath().replace('\\', '/'),
                staged.detail());
        assertEquals(2, staged.sourceLine(),
                "the dynamic import of a failing CommonJS child must preserve the child's authored throw line: "
                        + staged.detail());
        assertTrue(staged.sourceColumn() > 0, staged.detail());
    }

    @Test
    void workspaceBuiltinSupportsStaticNativeEsmImports() throws Exception {
        write("workspace-native.mjs", "import { createWorkspace } from 'nekojs/jsx-workspace';\n"
                + "export const factoryType = typeof createWorkspace;\n");
        Value exports = asValue(host.loadEntry("./server_scripts/src/workspace-native.mjs"));
        assertEquals("function", exports.getMember("factoryType").asString());
    }

    @Test
    void hiddenNonwindowCallbacksRequirePublishedVisibleTargets() throws Exception {
        write("hidden-dispatch.cjs", """
                const { UI } = require('nekojs/jsx-runtime');
                const adapter = {
                  isOwnerThread: () => true, enqueue: work => { work(); return true; },
                  supportsPrimitive: () => true, measureText: () => ({width: 4, height: 9}),
                  layout() {}, reportDiagnostic() {},
                  begin: () => ({create: () => ({}), update() {}, order() {}, remove() {}, commit() {}, rollback() {}})
                };
                let calls = 0;
                const root = UI.createRoot(() => UI.element('panel', {visible: false,
                  children: UI.element('button', {id: 'hidden-action', text: 'Hidden', onClick: () => calls++})
                }), adapter, {viewport: {width: 200, height: 120}});
                const dispatched = root.dispatch('hidden-action', 'click', {});
                root.close();
                module.exports = {dispatched, calls};
                """);
        Value proof = asValue(host.loadEntry("./server_scripts/src/hidden-dispatch.cjs"));
        assertEquals(false, proof.getMember("dispatched").asBoolean(),
                "Hidden nonwindow descendants must not receive explicit dispatch");
        assertEquals(0, proof.getMember("calls").asInt());
    }

    @Test
    void automaticJsxUiRuntimePassesTheFakeHostContract() throws Exception {
        boot(new SandboxConfig(false, false, false, false, true, true, true, true,
                SandboxConfig.PACK_SYNC_OFF, false, false));
        try (var input = getClass().getResourceAsStream("/nekojs/language-ts-examples/tsx/ui-core.tsx")) {
            assertNotNull(input, "the fake-host example must exist");
            write("ui-core.tsx", new String(input.readAllBytes(), StandardCharsets.UTF_8));
        }

        Value exports = asValue(host.loadEntry("./server_scripts/src/ui-core.tsx"));
        Value proof = exports.getMember("uiCoreProof");
        assertEquals(true, proof.getMember("passed").asBoolean());
        assertEquals(16, proof.getMember("primitives").asInt());
        assertEquals("b,a,c", proof.getMember("keyedOrder").asString());
        assertEquals("render,component,layout,host-update,event", proof.getMember("diagnostics").asString());
        assertEquals(true, proof.getMember("visualProps").asBoolean(),
                "panel/image/label visual props must reach host nodes from the script path");
        assertEquals(true, proof.getMember("disposed").asBoolean());
    }

    private static Value asValue(Object exports) {
        assertTrue(exports instanceof Value, "host must return a guest Value, was: " + exports);
        return (Value) exports;
    }

    private static NekoJSPaths pathsFor(Path gameDir) throws Exception {
        Constructor<NekoJSPaths> constructor = NekoJSPaths.class.getDeclaredConstructor(Path.class);
        constructor.setAccessible(true);
        return constructor.newInstance(gameDir);
    }

    @Test
    void classicFactoryAndExternalTransformsShareTheRegisteredRuntime() throws Exception {
        write("external.js", """
                import { createElement } from 'nekojs';
                import { Fragment } from 'nekojs/jsx-runtime';
                export const label = __nekoJsxFactory('label', { id: 'title' }, 'Hello');
                const list = __nekoJsxFactory(__nekoJsxFragment, null, [label]);
                const keyed = createElement('label', {...label.props, key: 'first'}, 'Hello');
                export const valid = list.type === Fragment && list.children[0] === label
                    && keyed.key === 'first' && !('key' in keyed.props) && keyed.children[0] === 'Hello';
                """);
        var exports = asValue(host.loadEntry("./server_scripts/src/external.js"));
        var value = exports.getMember("label");
        assertTrue(value.getMember("$$nekoJsx").asBoolean());
        assertEquals("label", value.getMember("type").asString());
        assertEquals("label", value.getMember("tag").asString());
        assertEquals("title", value.getMember("props").getMember("id").asString());
        assertEquals("Hello", value.getMember("children").getArrayElement(0).asString());
        assertTrue(exports.getMember("valid").asBoolean());
    }

    @Test
    void leadingPragmasSelectTheFactoryAndFragmentForOneFile() throws Exception {
        boot(new SandboxConfig(false, false, false, false, true, true, true, true,
                SandboxConfig.PACK_SYNC_OFF, false, false));
        write("custom.tsx", """
                /** @jsxRuntime classic */
                /** @jsx Kit.render */
                /** @jsxFrag Kit.group */
                const Kit = {
                  group: 'group', prefix: 'custom:',
                  render(type: string, props: object | null, child?: string) {
                    return this.prefix + type + (child ? '/' + child : '')
                  }
                }
                export const result = <><label/></>
                """);
        var custom = asValue(host.loadEntry("./server_scripts/src/custom.tsx"));
        assertEquals("custom:group/custom:label", custom.getMember("result").asString());
        write("same-dir.tsx", """
                const example = '/** @jsx fake */'
                /** @jsxRuntime classic */
                /** @jsx fake */
                export const result = <label/>.type
                """);
        var other = asValue(host.loadEntry("./server_scripts/src/same-dir.tsx"));
        assertEquals("label", other.getMember("result").asString());
    }

    @Test
    void automaticPragmaUsesTheSelectedRuntimeAndClassicSurvivesTopLevelShadowing() throws Exception {
        Files.createDirectories(paths.serverScripts().resolve("src/custom"));
        write("custom/jsx-runtime.js", """
                export const Fragment = 'group'
                export function jsx(tag, props) { return tag + (props ? ':' + props.children : '') }
                """);
        write("auto.jsx", """
                /* @jsxRuntime automatic */
                /* @jsxImportSource ./custom */
                export const result = <><button/></>
                """);
        var auto = asValue(host.loadEntry("./server_scripts/src/auto.jsx"));
        assertEquals("group:button", auto.getMember("result").asString());
        write("shadow.tsx", """
                const globalThis = {}, __nekoJsxFactory = false, __nekoJsxFragment = false
                export const result = <><label/></>.children[0].type
                """);
        var shadow = asValue(host.loadEntry("./server_scripts/src/shadow.tsx"));
        assertEquals("label", shadow.getMember("result").asString());
    }

    @Test
    void tagExpressionsAndTokenBoundariesWorkInBothRuntimes() throws Exception {
        for (boolean automatic : new boolean[]{false, true}) {
            if (automatic) boot(new SandboxConfig(false, false, false, false, true, true, true, true,
                    SandboxConfig.PACK_SYNC_OFF, false, false));
            write("tags.tsx", """
                    function étiquette() { return<label /* caption */ text="&copy; &eacute; &Omega;"/> }
                    const Kit = { Row: étiquette };
                    function render(this: typeof étiquette, globalThis: object) {
                      const c = <this/>;
                      const q = <Kit . Row>hello\s\s\s
                    </Kit . Row>;
                      return c.type === étiquette && q.type === c.type && q.props.children === 'hello'
                         && typeof<label/> === 'object' && <étiquette/>.type().props.text === '© é Ω';
                    }
                    function* rows() { yield<label/> }
                    function fail() { throw<button/> }
                    let caught;
                    try { fail() } catch (e) { caught = e.type }
                    export const ok = render.call(étiquette, {}) && rows().next().value.type === 'label'
                        && caught === 'button';
                    """);
            var exports = asValue(host.loadEntry("./server_scripts/src/tags.tsx"));
            assertTrue(exports.getMember("ok").asBoolean());
        }
    }

    @Test
    void snapshotsPreserveAliasesRejectCyclesAndAvoidRedundantSignalWrites() throws Exception {
        write("snapshot.js", """
                import { UI, jsx } from 'nekojs/jsx-runtime';
                const shared = { id: 1, ['__proto__']: 'safe' };
                const props = jsx('row', { first: shared, second: [shared], other: { id: 1 } }).props;
                const s = UI.createSignal(shared);
                const own = s.get();
                shared.id = 2;
                shared.child = shared;
                let rejected = false;
                try { jsx('row', { shared }) } catch (e) { rejected = e.message.includes('cycles') }
                export const ok = rejected && props.first === props.second[0] && props.first !== props.other
                    && props.first.hasOwnProperty('id') && props.first.__proto__ === 'safe'
                    && props.first.id === 1 && Object.isFrozen(props.first)
                    && s.set(own) === false && s.update(v => v) === false && s.get() === own
                    && s.set({id: 3}) === true && s.get().id === 3;
                """);
        assertTrue(asValue(host.loadEntry("./server_scripts/src/snapshot.js")).getMember("ok").asBoolean());
    }

}
