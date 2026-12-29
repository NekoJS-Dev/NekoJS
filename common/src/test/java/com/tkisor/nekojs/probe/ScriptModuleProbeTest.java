package com.tkisor.nekojs.probe;

import com.tkisor.nekojs.api.catalog.NekoScriptCatalogSnapshot;
import com.tkisor.nekojs.api.data.NekoId;
import com.tkisor.nekojs.api.module.ModuleApi;
import com.tkisor.nekojs.api.module.ModuleContract;
import com.tkisor.nekojs.api.module.ModuleNames;
import com.tkisor.nekojs.api.module.ModuleType;
import com.tkisor.nekojs.api.module.ScriptModule;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.core.module.ScriptModuleCatalog;
import com.tkisor.nekojs.core.plugin.ScriptCompilersPoint;
import com.tkisor.nekojs.core.plugin.ScriptModulesPoint;
import com.tkisor.nekojs.probe.backend.python.PythonModuleDeclarations;
import com.tkisor.nekojs.probe.backend.python.PythonProbeBackend;
import com.tkisor.nekojs.probe.backend.typescript.TypeScriptModuleDeclarations;
import com.tkisor.nekojs.probe.backend.typescript.TypeScriptProbeBackend;
import com.tkisor.nekojs.probe.ir.TypeReflector;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.tkisor.nekojs.api.module.ModuleType.Primitive.*;
import static org.junit.jupiter.api.Assertions.*;

class ScriptModuleProbeTest {
    @BeforeAll
    static void initialize() {
        TestPlatformInit.ensureInitialized();
    }

    @Test
    void bundledTypesPreserveAuthoredSignaturesAndJsxNamespace() {
        var modules = ScriptModulesPoint.bundled().contracts();
        String ts = TypeScriptModuleDeclarations.render(modules);
        assertEquals(ts, TypeScriptModuleDeclarations.render(modules.reversed()));
        assertFalse(ts.contains("node:example"), ts);
        assertFalse(ts.contains("error-dashboard"), ts);
        assertFalse(ts.contains("export declare "), ts);
        assertTrue(ts.contains("declare module 'nekojs/jsx-runtime' {"), ts);
        assertTrue(ts.contains("declare module 'nekojs/jsx-dev-runtime' {"), ts);
        assertTrue(ts.contains("export const jsxDEV:"), ts);
        assertTrue(ts.contains("export namespace JSX {"), ts);
        assertTrue(ts.contains("interface IntrinsicElements"), ts);
        assertTrue(ts.contains("type NekoUiUpdater<T> = (current: T) => T"), ts);
        assertTrue(ts.contains("createRoot(render: NekoUiRender"), ts);
        assertTrue(ts.contains("NekoUiStore<State>"), ts);
        assertTrue(ts.contains("declare module 'nekojs/jsx-workspace' {"), ts);
        assertTrue(ts.contains("export const createWorkspace:"), ts);
        assertTrue(ts.contains("join(...parts: string[]): string"), ts);
        assertTrue(ts.contains("export const nextTick:"), ts);
        assertTrue(ts.contains("export const promises:"), ts);
        assertTrue(ts.contains("isProxy(_value: unknown): _value is object"), ts);
        var py = PythonModuleDeclarations.render(modules);
        assertEquals(py, PythonModuleDeclarations.render(modules.reversed()));
        String events = py.get("nekojs/modules/node/events/__init__.pyi");
        assertTrue(events.contains("def __call__(self) -> _EventEmitter"), events);
        String path = py.get("nekojs/modules/node/path/__init__.pyi");
        assertTrue(path.contains("class NekoPathModule(NekoPathApi, _t.Protocol)"), path);
        assertTrue(path.contains("def join(*parts: str) -> str"), path);
        String timers = py.get("nekojs/modules/node/timers/promises/__init__.pyi");
        assertTrue(timers.contains("def setTimeout(delay: float, value: _T) -> _t.Awaitable[_T]"), timers);
        for (var module : modules) {
            for (String specifier : module.specifiers()) {
                String name = ModuleNames.pythonPath(specifier);
                assertEquals(specifier, ModuleNames.fromPythonPath(name).orElseThrow());
                assertTrue(py.containsKey(name.replace('.', '/') + "/__init__.pyi"), specifier);
            }
        }
    }

    @Test
    void oneModuleSnapshotFeedsBothBackendsWithoutRunningGuestCode() throws IOException {
        var builder = new ScriptModuleCatalog.Builder(ScriptCompilersPoint.bundled());
        var registrar = builder.scopedTo("cross_language");
        registrar.register(ScriptModule.builder("example:public").alias("public-utils").source("public.ts", """
                export * from "math-utils"
                import { add as plus } from "example:math"
                export { plus as default }
                export { greet as welcome } from "example:greetings"
                export * as names from "example:greetings"
                export type { Parent as Model } from "example:overlay"
                """).build());
        registrar.register(ScriptModule.builder("example:points").source("points.py", """
                from nekojs.modules.example.geometry import Point as P
                from nekojs.modules.example.math import add
                def make(x: int) -> P:
                    return P(add(x, 1))
                """).build());
        registrar.register(ScriptModule.builder("example:box").source("box.ts", """
                import { type Point as Corner } from "example:geometry"
                import type { Parent as Base } from "example:overlay"
                export interface Box { corner: Corner }
                export function origin(box: Box): Corner { return box.corner }
                export function inherited(p: Base<number>): number { return p.inherited }
                """).build());
        registrar.register(ScriptModule.builder("example:geometry").source("geometry.ts", """
                export class Point {
                    x: number
                    constructor(x: number) { this.x = x }
                }
                """).build());
        registrar.register(ScriptModule.builder("example:math").alias("math-utils").source("math.py", """
                def add(a: int, b: int) -> int:
                    return a + b
                """).build());
        registrar.register(ScriptModule.builder("example:greetings").source("greetings.ts", """
                import type { Point as GlobalPoint } from "example:geometry"
                import type { Parent as UnusedBase } from "example:overlay"
                declare global {
                    interface NekoProbeFixture { point: GlobalPoint; box: LocalBox }
                }
                type LocalBox = { size: number }
                throw new Error("Guest code must not run during Probe");
                export function greet(name: string, suffix?: string): string {
                    return "hello " + name + (suffix ?? "");
                }
                export function prefix(marker: string = ">", text: string): string {
                    return marker + text;
                }
                """).build());
        registrar.register(ScriptModule.builder("example:private").source("private.js", "throw 'private'")
                .format(ScriptModule.Format.RESOURCE).build());
        registrar.register(ScriptModule.builder("example:overlay").source("overlay.ts", """
                export interface Parent<T> { inherited: T }
                export interface Surface extends Parent<string> { changed: unknown }
                const original: Surface = { inherited: "ok", changed: 12 };
                module.exports = original;
                """).format(ScriptModule.Format.COMMON_JS).api(new ModuleApi(List.of(
                        new ModuleApi.Value("changed", INT),
                        new ModuleApi.Value("added", BOOLEAN)), List.of())).build());
        registrar.register(ScriptModule.builder("example:common").source("common.cjs", """
                module.exports = { default: "label", count: 2 }
                """).format(ScriptModule.Format.COMMON_JS).build());
        var contracts = new ArrayList<>(builder.freeze().contracts());
        contracts.add(syntheticApi());
        var snapshot = new NekoScriptCatalogSnapshot(List.of(), List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), null, Map.of(),
                List.of(), List.of(), List.of(), List.of(), contracts);
        contracts.clear();
        assertEquals(9, snapshot.scriptModules().size());
        var points = snapshot.scriptModules().stream().filter(m -> m.id().equals("example:points")).findFirst().orElseThrow();
        assertEquals(List.of(new ModuleApi.TypeImport("example:geometry", "Point", "P")), points.api().typeImports());
        assertThrows(UnsupportedOperationException.class, () -> snapshot.scriptModules().clear());

        Path output = Files.createDirectories(Path.of("build/probe-ts-modules"));
        var config = new ProbeConfig(true, ".neko_probe", new ProbeConfig.ScanConfig(
                List.of("com.tkisor.nekojs.api"), List.of(), List.of(), List.of(), 1, "SMART"));
        var paths = NekoJSPaths.fromGameDir(output);
        var classes = List.<Class<?>>of(NekoId.class);
        var types = classes.stream().map(type -> new TypeReflector().reflect(type)).toList();
        var tsFiles = new TypeScriptProbeBackend().render(
                new ProbeContext.Of(snapshot, classes, config, paths, "typescript", output, types));
        String ts = tsFiles.get("@manual/modules.d.ts");
        assertNotNull(ts);
        assertFalse(ts.contains("example:private"), ts);
        assertTrue(ts.contains("import type { Point as P } from 'example:geometry';"), ts);
        assertTrue(ts.contains("export function make(x: number): P;"), ts);
        assertTrue(ts.contains("import type { Point as Corner } from 'example:geometry';"), ts);
        assertTrue(ts.contains("import type { Parent as Base } from 'example:overlay';"), ts);
        assertTrue(ts.contains("export function add(a: number, b: number): number;"), ts);
        assertTrue(ts.contains("import type { Point as GlobalPoint } from 'example:geometry';"), ts);
        assertFalse(ts.contains("UnusedBase"), ts);
        assertTrue(ts.contains("interface NekoProbeFixture { point: GlobalPoint; box: LocalBox }"), ts);
        assertTrue(ts.contains("export function greet(name: string, suffix?: string): string;"), ts);
        assertTrue(ts.contains("export function prefix(marker: string | undefined, text: string): string;"), ts);
        assertFalse(ts.contains("export { default } from 'example:math'"), ts);
        assertTrue(ts.contains("declare function require(id: 'math-utils'): typeof import('example:math');"), ts);
        assertTrue(ts.contains("export const inherited: Surface[\"inherited\"];"), ts);
        assertTrue(ts.contains("export const changed: number;"), ts);
        assertTrue(ts.contains("export const added: boolean;"), ts);
        Files.writeString(output.resolve("cross-language.d.ts"), ts);

        var py = new PythonProbeBackend().render(
                new ProbeContext.Of(snapshot, classes, config, paths, "python", output, types));
        String math = py.get("nekojs/modules/example/math/__init__.pyi");
        String greetings = py.get("nekojs/modules/example/greetings/__init__.pyi");
        var forwarded = py.get("nekojs/modules/example/public/__init__.pyi");
        assertTrue(forwarded.contains("from nekojs.modules.example.math import add as add"), forwarded);
        assertTrue(forwarded.contains("from nekojs.modules.example.math import add as default"), forwarded);
        assertTrue(forwarded.contains("import nekojs.modules.example.greetings as names"), forwarded);
        assertTrue(forwarded.contains("__all__ = ['add', 'welcome', 'names', 'Model', 'default', "), forwarded);
        assertTrue(forwarded.contains("from nekojs.modules.example.overlay import Parent as Model"), forwarded);
        var pointStub = py.get("nekojs/modules/example/points/__init__.pyi");
        assertTrue(pointStub.contains("from nekojs.modules.example.geometry import Point as _Point"), pointStub);
        assertTrue(pointStub.contains("def make(x: int) -> _Point:"), pointStub);
        assertFalse(pointStub.contains("import add"), pointStub);
        assertNotNull(math);
        assertNotNull(greetings);
        assertTrue(math.contains("def add(a: int, b: int) -> int"), math);
        assertTrue(greetings.contains("def greet(name: str, suffix: str = ...) -> str"), greetings);
        assertTrue(greetings.contains("def prefix(marker: str, text: str) -> str"), greetings);
        String alias = ModuleNames.pythonPath("math-utils").replace('.', '/') + "/__init__.pyi";
        assertTrue(py.get(alias).contains("from nekojs.modules.example.math import add as add"));
        assertTrue(py.containsKey("nekojs/modules/example/__init__.pyi"));
        assertFalse(py.containsKey("nekojs/modules/example/private/__init__.pyi"));
        String shapes = py.get("nekojs/modules/example/shapes/__init__.pyi");
        assertTrue(shapes.contains("def __init__(self, x: int) -> None"), shapes);
        assertTrue(shapes.contains("def label(self) -> str"), shapes);
        assertTrue(shapes.contains("@staticmethod\n    def origin() -> Point"), shapes);
        assertTrue(shapes.contains("def pair() -> tuple[int, int]"), shapes);
        String common = py.get("nekojs/modules/example/common/__init__.pyi");
        assertTrue(common.contains("    default: str"), common);
        assertTrue(common.contains("    count: float"), common);
        String overlay = py.get("nekojs/modules/example/overlay/__init__.pyi");
        assertTrue(overlay.contains("class Surface(Parent[str], _t.Protocol)"), overlay);
        assertTrue(overlay.contains("inherited: str"), overlay);
        assertTrue(overlay.contains("    changed: int"), overlay);
        assertTrue(overlay.contains("    added: bool"), overlay);
        assertTrue(overlay.contains("default: _Shape"), overlay);
        assertTrue(overlay.contains("changed: int"), overlay);
        assertTrue(overlay.contains("added: bool"), overlay);
    }

    @Test
    void explicitOverridesAndUnknownTypesStayLocalToTheirTarget() {
        var api = new ModuleApi(List.of(new ModuleApi.Value("opaque", new ModuleType() {})), List.of());
        var module = new ModuleContract("mod:values", List.of("mod:alias"), "private.custom", "custom:language",
                ScriptModule.Format.ES_MODULE, api, Map.of("typescript",
                "declare module 'mod:values' { const value: 9; export default value; }"));
        String ts = TypeScriptModuleDeclarations.render(List.of(module));
        assertTrue(ts.contains("export { default } from 'mod:values';"), ts);
        assertFalse(ts.contains("opaque"), ts);
        var py = PythonModuleDeclarations.render(List.of(module));
        String python = py.get("nekojs/modules/mod/values/__init__.pyi");
        assertTrue(python.contains("opaque: _t.Any"), python);
        var customPython = new ModuleContract(module.id(), module.aliases(), module.filename(), module.frontend(),
                module.format(), api, Map.of("python", "opaque: bytes"));
        String opaque = TypeScriptModuleDeclarations.render(List.of(customPython));
        assertTrue(opaque.contains("export const opaque: unknown;"), opaque);
        assertFalse(opaque.contains("export { default }"), opaque);
        assertEquals("opaque: bytes\n", PythonModuleDeclarations.render(List.of(customPython))
                .get("nekojs/modules/mod/values/__init__.pyi"));
    }

    private static ModuleContract syntheticApi() {
        var point = new ModuleType.Named("Point");
        var shape = new ModuleType.Shape(List.of(
                new ModuleType.Member("x", INT, false, true, false),
                new ModuleType.Member("label", new ModuleType.Function(new ModuleType.Signature(List.of(), STRING))),
                new ModuleType.Member("origin", new ModuleType.Function(new ModuleType.Signature(List.of(), point)),
                        false, true, true)));
        var ctor = new ModuleType.Constructor(point, List.of(new ModuleType.Signature(
                List.of(new ModuleType.Parameter("x", INT, false, false)), point)));
        var variable = new ModuleType.Named("T");
        var echo = new ModuleType.Function(new ModuleType.Signature(List.of("T"),
                List.of(new ModuleType.Parameter("input", variable, false, false)), variable));
        var pair = new ModuleType.Function(new ModuleType.Signature(List.of(), new ModuleType.Tuple(List.of(INT, INT))));
        var api = new ModuleApi(List.of(new ModuleApi.Value("Point", ctor), new ModuleApi.Value("echo", echo),
                new ModuleApi.Value("pair", pair), new ModuleApi.Value("kind", new ModuleType.Union(List.of(
                new ModuleType.Literal("a"), new ModuleType.Literal("b"))))), List.of(new ModuleApi.Definition("Point", shape)));
        return new ModuleContract("example:shapes", List.of("example:more/shapes"), "demo.custom", "example:custom",
                ScriptModule.Format.COMMON_JS, api, Map.of());
    }
}
