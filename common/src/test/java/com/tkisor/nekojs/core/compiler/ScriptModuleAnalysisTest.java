package com.tkisor.nekojs.core.compiler;

import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.api.compiler.IScriptCompiler;
import com.tkisor.nekojs.api.compiler.ScriptCompileResult;
import com.tkisor.nekojs.api.module.ModuleApi;
import com.tkisor.nekojs.api.module.ModuleContract;
import com.tkisor.nekojs.api.module.ModuleIndex;
import com.tkisor.nekojs.api.module.ModuleNames;
import com.tkisor.nekojs.api.module.ModuleType;
import com.tkisor.nekojs.api.module.ModuleType.*;
import com.tkisor.nekojs.api.module.ScriptModule;
import com.tkisor.nekojs.core.compiler.ecma.EcmaDialect;
import com.tkisor.nekojs.core.compiler.python.PythonToJsCompiler;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static com.tkisor.nekojs.api.module.ModuleType.Primitive.*;
import static org.junit.jupiter.api.Assertions.*;

class ScriptModuleAnalysisTest {
    private static final CompileOptions OPTIONS = CompileOptions.builtin(CompileOptions.Purpose.SCRIPT_MODULE);

    @Test
    void describeIsIndependentOfEmissionAndEvaluation() throws Exception {
        IScriptCompiler compiler = (file, source, options) -> {
            fail("Static description must not implicitly invoke compilation");
            return ScriptCompileResult.codeOnly(source);
        };
        assertTrue(compiler.describe(Path.of("empty.ext"), "", OPTIONS).isEmpty());
        var api = ts("""
                throw new Error("Never run the module while collecting editor declarations")
                export const version = 2
                export const dynamic = performSideEffect()
                export const enabled: boolean = true
                """);
        assertEquals(NUMBER, value(api, "version"));
        assertEquals(UNKNOWN, value(api, "dynamic"));
        assertEquals(BOOLEAN, value(api, "enabled"));
    }

    @Test
    void literalsInformDirectReturnsButNeverGuessBranchOrDynamicResults() {
        var api = ts("""
                export const version = () => 42
                export function status() { return "ready" }
                export const enabled = { get active() { return true }, getValue() { return null } }
                export const dynamic = mode ? getA : getB
                export const selected = () => mode ? 1 : "a"
                export function maybe(mode: boolean) { if (mode) return 1; return "a" }
                export function call() { return fetchValue() }
                export async function delayed() { return "value" }
                /** @returns {number | string} */
                export const documented = () => "value"
                """);
        assertEquals(NUMBER, signature(api, "version").returns());
        assertEquals(STRING, signature(api, "status").returns());
        var object = assertInstanceOf(Shape.class, value(api, "enabled"));
        assertEquals(BOOLEAN, object.members().getFirst().type());
        assertEquals(NULL, assertInstanceOf(Function.class, object.members().getLast().type())
                .signatures().getFirst().returns());
        assertEquals(UNKNOWN, value(api, "dynamic"));
        for (String name : List.of("selected", "maybe", "call", "delayed")) {
            assertEquals(UNKNOWN, signature(api, name).returns(), name);
        }
        assertEquals(new Union(List.of(NUMBER, STRING)), signature(api, "documented").returns());

        var python = PythonToJsCompiler.describe(Path.of("status.py"), """
                def status(): return "ready"
                def invoke(): return lookup()
                def branch(mode):
                    if mode: return 1
                    return "a"
                """);
        assertEquals(STRING, signature(python, "status").returns());
        assertEquals(UNKNOWN, signature(python, "invoke").returns());
        assertEquals(UNKNOWN, signature(python, "branch").returns());
    }

    @Test
    void typescriptRetainsPublicTypeSyntaxAndFollowsOnlyReachablePrivateTypes() {
        String source = """
                type Internal = number
                type Unused = { debug: boolean }
                export interface Tree<T> { readonly value: T; next?: Tree<T> }
                export type Text = "a" | "b"
                export type Choice<T> = T extends string ? T : never
                export declare namespace JSX { interface Element { tag: string } }
                /** Make a tree. */
                export function make<T>(value: T, count?: Internal, ...labels: string[]): Tree<T> {
                    return { value }
                }
                """;
        var api = ts(source);
        assertEquals(List.of("Tree", "Text", "Choice", "JSX", "Internal"),
                api.types().stream().map(ModuleApi.Definition::name).toList());
        var tree = type(api, "Tree");
        assertEquals("typescript", tree.authored().language());
        assertEquals("export interface Tree<T> { readonly value: T; next?: Tree<T> }", tree.authored().source());
        assertEquals(List.of("T"), tree.typeParameters());
        var fields = assertInstanceOf(Shape.class, tree.type()).members();
        assertTrue(fields.getFirst().readonly());
        assertTrue(fields.getLast().optional());
        assertEquals(new Named("Tree", List.of(new Named("T"))), fields.getLast().type());
        assertNull(type(api, "Internal").authored());
        assertEquals("export type Choice<T> = T extends string ? T : never", type(api, "Choice").authored().source());
        assertEquals("export declare namespace JSX { interface Element { tag: string } }", type(api, "JSX").authored().source());
        assertEquals("Make a tree.", api.values().getFirst().documentation());
        var make = signature(api, "make");
        assertEquals(List.of("T"), make.typeParameters());
        assertEquals(new Named("Tree", List.of(new Named("T"))), make.returns());
        assertEquals(List.of(new Parameter("value", new Named("T"), false, false),
                new Parameter("count", new Named("Internal"), true, false),
                new Parameter("labels", STRING, false, true)), make.parameters());
        var js = EcmaDialect.TYPESCRIPT.compile(Path.of("tree.ts"), source, OPTIONS).code();
        assertFalse(js.contains("interface"));
        assertFalse(js.contains("namespace"));
        assertFalse(js.contains("Internal"));
    }

    @Test
    void namedReexportsResolveForwardBindingsAndOverloads() {
        var api = ts("""
                export { local as renamed }
                export type { Hidden as Label }
                type Hidden = string
                function local(s: string): number;
                function local(n: number): string;
                function local(x: unknown): unknown { return x }
                export const fn = (a: number, b: string = "x"): string => b
                export default function (value: boolean): boolean { return value }
                """);
        assertEquals(List.of("renamed", "fn", "default"), names(api));
        assertEquals(STRING, type(api, "Label").type());
        var signatures = assertInstanceOf(Function.class, value(api, "renamed")).signatures();
        assertEquals(List.of(NUMBER, STRING), signatures.stream().map(Signature::returns).toList());
        assertTrue(signature(api, "fn").parameters().getLast().optional());
        assertEquals(BOOLEAN, signature(api, "default").returns());
    }

    @Test
    void commonJsPropertyNamedDefaultBelongsToTheWholeExportsObject() {
        for (var source : List.of(
                "module.exports = { default: 'label', count: 2 }",
                "exports.default = 'label'; exports.count = 2",
                "module.exports = { default: true }; module.exports.default = 'label'; module.exports.count = 2")) {
            var api = ts(source);
            assertEquals(NUMBER, value(api, "count"));
            var object = assertInstanceOf(Shape.class, value(api, "default"));
            assertEquals(List.of(new Member("default", STRING), new Member("count", NUMBER)), object.members());
        }
        assertEquals(NUMBER, value(ts("exports.default = 'discarded'; module.exports = 42"), "default"));
        assertEquals(STRING, value(ts("export default 'esm'"), "default"));
    }

    @Test
    void typedCommonJsRootExposesInheritedAndOverloadedMethodsWithNamedDefault() {
        var api = ts("""
                export interface Base {
                    readonly sep: string
                    join(...parts: string[]): string
                }
                export interface Path extends Base {
                    basename(path: string): string
                    basename(path: string, suffix: string): string
                    readonly posix: Base
                    test: (name: string) => boolean
                }
                const path: Path = makePath()
                module.exports = path
                """);
        assertEquals(List.of("sep", "join", "basename", "posix", "test", "default"), names(api));
        assertEquals(new Named("Path"), value(api, "default"));
        assertEquals(new Named("Base"), value(api, "posix"));
        assertEquals(new Parameter("parts", STRING, false, true), signature(api, "join").parameters().getFirst());
        assertEquals(2, assertInstanceOf(Function.class, value(api, "basename")).signatures().size());
        assertEquals(BOOLEAN, signature(api, "test").returns());
    }

    @Test
    void renamedTypesAndGenericHeritagePreserveLexicalParameters() {
        var api = ts("""
                export interface Base<T> {
                    readonly current: T
                    set(value: T): T[]
                    echo<T>(value: T): T
                }
                export type { Base as Container }
                interface Child extends Base<string> { readonly valid: boolean }
                module.exports = <Child>lookup()
                """);
        assertEquals(STRING, value(api, "current"));
        assertEquals(new Array(STRING), signature(api, "set").returns());
        assertEquals(STRING, signature(api, "set").parameters().getFirst().type());
        assertEquals(new Named("T"), signature(api, "echo").returns());
        assertEquals(new Named("Base", List.of(new Named("T"))), type(api, "Container").type());
        assertNull(type(api, "Container").authored());
        assertNotNull(type(api, "Base").authored());
    }

    @Test
    void callableInterfacesPreserveConstructorsWithoutPublishingSyntheticProperties() {
        var api = ts("""
                export interface Entity { readonly ready: boolean; update(): this }
                export interface Factory {
                    readonly enabled: boolean
                    new (name: string): Entity
                    new (id: number): Entity
                    (name: string): Entity
                    (id: number): Entity
                    [Symbol.iterator](): IterableIterator<Entity>
                }
                export type Creator = new (name: string) => Entity
                class Entity { ready = true; update() { return this } }
                const factory: Factory = getFactory()
                module.exports = factory
                """);
        var factory = assertInstanceOf(Shape.class, type(api, "Factory").type());
        assertEquals(List.of("enabled", "default"), names(api));
        assertEquals(List.of(new Member("enabled", BOOLEAN, false, true, false)), factory.members());
        assertEquals(2, factory.calls().size());
        assertEquals(2, factory.constructors().size());
        assertEquals(new Named("Entity"), factory.constructors().getFirst().returns());
        var creator = assertInstanceOf(Shape.class, type(api, "Creator").type());
        assertEquals(1, creator.constructors().size());
        var entity = assertInstanceOf(Shape.class, type(api, "Entity").type());
        var update = assertInstanceOf(Function.class, entity.members().getLast().type());
        assertEquals(new Named("Entity"), update.signatures().getFirst().returns());
    }

    @Test
    void objectExportsUseLexicalBindingsAndIgnoreStringsCommentsAndUncalledBodies() {
        var api = ts("""
                const fake = "module.exports = { fake: true }";
                // exports.fake = 1
                function unused() { module.exports = { bogus: 1 } }
                ;(function () {
                    const count = 5;
                    const echo = (text: string): string => text
                    module.exports = Object.freeze({
                        count, echo,
                        sum(x: number, y?: number): number { return x + (y || 0) },
                        nested: { active: true }
                    })
                    module.exports["label"] = "ok"
                    exports.orphan = false
                })()
                """);
        assertEquals(List.of("count", "echo", "sum", "nested", "label"), names(api));
        assertEquals(NUMBER, value(api, "count"));
        assertEquals(STRING, signature(api, "echo").returns());
        assertTrue(signature(api, "sum").parameters().getLast().optional());
        assertEquals(new Shape(List.of(new Member("active", BOOLEAN))), value(api, "nested"));
        assertTrue(ts("const module = {}; module.exports = { shadow: true }").isEmpty());
        assertTrue(ts("const exports = {}; exports.notPublic = true").isEmpty());
    }

    @Test
    void objectExportsDistinguishComputedKeysFromSpreadAndReadMemberDocs() {
        var api = EcmaDialect.JAVASCRIPT.describe(Path.of("object.js"), """
                const extra = { nested: false }
                module.exports = {
                    [dynamicKey()]: { hidden: "value" },
                    [ "label" ]: "hello",
                    ...extra,
                    /** @param {number} n @returns {string} */
                    format(n) { return String(n) }
                }
                """, OPTIONS);
        assertEquals(List.of("label", "nested", "format"), names(api));
        assertEquals(BOOLEAN, value(api, "nested"));
        assertEquals(STRING, value(api, "label"));
        assertEquals(NUMBER, signature(api, "format").parameters().getFirst().type());
        assertEquals(STRING, signature(api, "format").returns());
    }

    @Test
    void javascriptUsesScannerOwnedDocCommentsAndRemainsPassThrough() {
        String source = """
                // /** @type {number} */
                exports.unknown = lookup()
                /** Adds values.
                 * @param {number} a
                 * @param {number} [b]
                 * @returns {number}
                 */
                exports.add = (a, b) => a + b
                /** @type {string[]} */
                exports.labels = external()
                /** @param {bad[} x */
                exports.loose = function (x) { return x }
                """;
        var js = EcmaDialect.JAVASCRIPT;
        var api = js.describe(Path.of("lib.cjs"), source, OPTIONS);
        assertEquals(UNKNOWN, value(api, "unknown"));
        assertEquals("Adds values.", api.values().get(1).documentation());
        assertEquals(NUMBER, signature(api, "add").returns());
        assertEquals(List.of(new Parameter("a", NUMBER, false, false), new Parameter("b", NUMBER, true, false)),
                signature(api, "add").parameters());
        assertEquals(new Array(STRING), value(api, "labels"));
        assertEquals(UNKNOWN, signature(api, "loose").parameters().getFirst().type());
        assertEquals(source, js.compile(Path.of("lib.cjs"), source, OPTIONS).code());
    }

    @Test
    void classInstancesHaveDedicatedConstructorsAndOnlyVisibleMembers() {
        var api = ts("""
                export class Greeter {
                    private hidden: string
                    #secret = false
                    constructor(readonly label: string, private id: number) {}
                    static create(label: string): Greeter { return new Greeter(label, 1) }
                    get active(): boolean { return true }
                    greet(name: string): string { return this.label + name }
                }
                """);
        var ctor = assertInstanceOf(Constructor.class, value(api, "Greeter"));
        assertEquals(new Named("Greeter"), ctor.instance());
        assertEquals(2, ctor.signatures().getFirst().parameters().size());
        var definition = type(api, "Greeter");
        assertNull(definition.authored(), "Executable class bodies cannot appear in ambient declarations");
        var members = assertInstanceOf(Shape.class, definition.type()).members();
        assertEquals(List.of("label", "create", "active", "greet"), members.stream().map(Member::name).toList());
        assertTrue(members.getFirst().readonly());
        assertTrue(members.get(1).isStatic());
        assertEquals(BOOLEAN, members.get(2).type());
    }

    @Test
    void jsxAndTsxExposeOnlyThePublicComponentSignature() {
        var tsx = EcmaDialect.TSX.describe(Path.of("widget.tsx"), """
                export interface Props { title: string }
                export function View(props: Props) { return <label text={props.title} /> }
                """, OPTIONS);
        assertEquals(new Named("Props"), signature(tsx, "View").parameters().getFirst().type());
        var jsx = EcmaDialect.JSX.describe(Path.of("widget.jsx"),
                "export const View = props => <label text={props.title} />", OPTIONS);
        assertEquals(List.of("View"), names(jsx));
        assertEquals("props", signature(jsx, "View").parameters().getFirst().name());
    }

    @Test
    void pythonBindingsDetermineNamesAndAnnotationsStayOutOfRuntimeCode() {
        String source = """
                from __future__ import annotations
                values: dict[str, list[int]] = {}
                def add(a: int, b: int = 1) -> int:
                    'Sum two values.'
                    return a + b
                def names(text: str, *suffix: str) -> str | None:
                    return text
                class Pair:
                    def __init__(self, n: int): self.n = n
                    @property
                    def active(self) -> bool: return True
                    @staticmethod
                    def of(n: int) -> 'Pair': return Pair(n)
                    def scale(self, k: float) -> float: return self.n * k
                """;
        var path = Path.of("lib.py");
        var api = PythonToJsCompiler.describe(path, source);
        assertEquals(List.of("values", "add", "names", "Pair"), names(api));
        assertEquals(new Named("Record", List.of(STRING, new Array(INT))), value(api, "values"));
        assertEquals(INT, signature(api, "add").returns());
        assertTrue(signature(api, "add").parameters().getLast().optional());
        assertEquals("Sum two values.", api.values().get(1).documentation());
        assertEquals(new Union(List.of(STRING, NULL)), signature(api, "names").returns());
        assertTrue(signature(api, "names").parameters().getLast().variadic());
        var constructor = assertInstanceOf(Constructor.class, value(api, "Pair"));
        assertEquals(List.of(new Parameter("n", INT, false, false)), constructor.signatures().getFirst().parameters());
        var members = assertInstanceOf(Shape.class, type(api, "Pair").type()).members();
        assertEquals(new Member("n", INT), members.getFirst());
        assertTrue(members.get(1).readonly());
        assertTrue(members.get(2).isStatic());
        assertEquals(1, assertInstanceOf(Function.class, members.getLast().type()).signatures().getFirst().parameters().size());
        String code = PythonToJsCompiler.compile(path, source, OPTIONS).code();
        assertFalse(code.contains("dict[str"));
        assertFalse(code.contains("from __future__"));
    }

    @Test
    void pythonForwardAnnotationsAndInheritedConstructorsUseOnlyStaticDeclarations() {
        var path = Path.of("geometry.py");
        String source = """
                def copy(points: 'list[Point]') -> 'dict[str, Point | None]':
                    return {}
                def opaque(invalid: 'list[') -> 'dynamic()': pass
                class Base:
                    def __init__(self, x: int):
                        self.x = x
                        self.label: str = get_label()
                class Point(Base):
                    def text(self) -> str: return self.label
                """;
        var api = PythonToJsCompiler.describe(path, source);
        assertEquals(new Array(new Named("Point")), signature(api, "copy").parameters().getFirst().type());
        assertEquals(new Named("Record", List.of(STRING, new Union(List.of(new Named("Point"), NULL)))),
                signature(api, "copy").returns());
        assertEquals(UNKNOWN, signature(api, "opaque").returns());
        assertEquals(UNKNOWN, signature(api, "opaque").parameters().getFirst().type());
        var point = assertInstanceOf(Constructor.class, value(api, "Point"));
        assertEquals(List.of(new Parameter("x", INT, false, false)), point.signatures().getFirst().parameters());
        assertEquals(new Named("Point"), point.signatures().getFirst().returns());
        var fields = assertInstanceOf(Shape.class, type(api, "Point").type()).members();
        assertEquals(new Member("x", INT), fields.getFirst());
        assertEquals(new Member("label", STRING), fields.get(1));
        var code = PythonToJsCompiler.compile(path, source, OPTIONS).code();
        assertFalse(code.contains("self.label:"));
        CompilerExecutionAssertions.parseModule(code);
    }

    @Test
    void pythonGeneratedPathsResolveBackToPublicModuleSpecifiers() {
        String unusual = "addon:math-lib/Fast";
        String source = """
                from nekojs.modules.example.math import add
                import nekojs.modules.node.path as paths
                import %s as fast
                from local.numbers import n
                """.formatted(ModuleNames.pythonPath(unusual));
        var code = PythonToJsCompiler.compile(Path.of("imports.py"), source, OPTIONS).code();
        assertTrue(code.contains("import { add as __nekoImport$add } from \"example:math\";"), code);
        assertTrue(code.contains("import * as paths from \"node:path\";"), code);
        assertTrue(code.contains("import * as fast from \"" + unusual + "\";"), code);
        assertTrue(code.contains("import { n as __nekoImport$n } from './local/numbers';"), code);
    }

    @Test
    void importedClassesUseConstructionOnlyForUnshadowedKnownConstructors() {
        var api = ts("""
                export class Point { constructor(readonly x: number) {} }
                export function create(x: number): Point { return new Point(x) }
                export interface Factory {
                    new (x: number): Point
                    (x: number): Point
                }
                export const factory: Factory = createFactory()
                """);
        var contract = new ModuleContract("example:geometry", List.of("example:geo"), "shape.ts",
                "nekojs:typescript", ScriptModule.Format.ES_MODULE, api, Map.of());
        var options = OPTIONS.withModules(ModuleIndex.of(List.of(contract)));
        String source = """
                from nekojs.modules.example.geometry import Point as P, create, factory
                import nekojs.modules.example.geo as geo
                Alias = geo.Point
                first = P(1)
                second = geo.Point(2)
                third = Alias(3)
                fourth = create(4)
                fifth = factory(5)
                def shadow(P, geo): return P(6) or geo.Point(7)
                """;
        var path = Path.of("consumer.py");
        var code = PythonToJsCompiler.compile(path, source, options).code();
        CompilerExecutionAssertions.parseModule(code);
        assertTrue(code.contains("new P(1)"), code);
        assertTrue(code.contains("new geo.Point(2)"), code);
        assertTrue(code.contains("new Alias(3)"), code);
        assertFalse(code.contains("new create("), code);
        assertFalse(code.contains("new factory("), code);
        assertFalse(code.contains("new P(6)"), code);
        assertFalse(code.contains("new geo.Point(7)"), code);
        assertFalse(PythonToJsCompiler.compile(path, source, OPTIONS).code().contains("new P(1)"),
                "A prior compilation must not leak constructor knowledge into an unrelated host");
    }

    private static ModuleApi ts(String source) {
        return EcmaDialect.TYPESCRIPT.describe(Path.of("lib.ts"), source, OPTIONS);
    }

    private static List<String> names(ModuleApi api) {
        return api.values().stream().map(ModuleApi.Value::name).toList();
    }

    private static ModuleType value(ModuleApi api, String name) {
        return api.values().stream().filter(v -> v.name().equals(name)).findFirst().orElseThrow().type();
    }

    private static ModuleApi.Definition type(ModuleApi api, String name) {
        return api.types().stream().filter(t -> t.name().equals(name)).findFirst().orElseThrow();
    }

    private static Signature signature(ModuleApi api, String name) {
        return assertInstanceOf(Function.class, value(api, name)).signatures().getFirst();
    }
}
