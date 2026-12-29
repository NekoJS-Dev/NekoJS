package com.tkisor.nekojs.core.compiler;

import com.tkisor.nekojs.api.compiler.CompileOptions.JsxRuntime;
import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.api.compiler.NekoCompileException;
import com.tkisor.nekojs.api.compiler.ScriptCompileResult;
import com.tkisor.nekojs.core.compiler.ecma.EcmaDialect;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LocalTypeCheckingTest {
    private static ScriptCompileResult compile(String source, boolean tsx, boolean checks) {
        var options = new CompileOptions(tsx ? JsxRuntime.AUTOMATIC : JsxRuntime.CLASSIC,
                true, CompileOptions.Purpose.USER_MODULE, checks);
        var compiler = tsx ? EcmaDialect.TSX : EcmaDialect.TYPESCRIPT;
        return compiler.compile(Path.of(tsx ? "test.tsx" : "test.ts"), source, options);
    }

    private static List<ScriptCompileResult.Finding> check(String source, boolean tsx) {
        var checked = compile(source, tsx, true);
        var off = compile(source, tsx, false);
        assertTrue(off.findings().isEmpty());
        assertEquals(off.code(), checked.code());
        assertEquals(off.sourceMap(), checked.sourceMap());
        return checked.findings();
    }

    @Test void reportsDefiniteContradictionsOnceOnTheAuthoredLiteralOrObject() {
        String source = """
                interface Machine {
                    id: string
                    speed: number
                    mode?: "auto" | "manual"
                }

                function start(machine: Machine) {
                    return machine.speed * 2
                }

                const a: Machine = { id: "mill", speed: "8" }
                const b: Machine = readConfig()
                const c = { id: "press", speed: 4, mode: "fast" } satisfies Machine
                const d = readConfig() as Machine

                start({ id: "dryer" })
                start({ ...readConfig(), speed: 4 })
                start(a)
                """;
        var findings = check(source, false);
        assertEquals(3, findings.size(), findings.toString());
        assertEquals(source.indexOf("\"8\""), findings.get(0).position().offset());
        assertEquals(source.indexOf("speed:"), findings.get(0).declaration().offset());
        assertEquals(source.indexOf("\"fast\""), findings.get(1).position().offset());
        assertTrue(findings.get(1).message().contains("auto | manual"));
        assertEquals(source.indexOf("{ id: \"dryer\""), findings.get(2).position().offset());
        assertTrue(findings.get(2).message().contains("Missing required field 'speed'"));
    }

    @Test void respectsUncertaintyOverridesAndLexicalScope() {
        String source = """
                import type { Remote } from "./missing"
                type Machine = {speed: number; id: string}
                const a: Machine = { speed: "8", ...dynamic }
                const b: Machine = { ...dynamic, speed: "bad" }
                const c: Machine = { [key]: 0, speed: value }
                const d: Machine = { id: "ok", get speed() { return data } }
                const e: Machine = value as any
                const f: Remote = {}
                const g: number = null
                function start(a: number) {}
                function run(start: any) { start("ok") }
                function overloaded(x: string): void
                function overloaded(x: number): void
                function overloaded(x: number | string) {}
                overloaded(true)
                """;
        var findings = check(source, false);
        assertEquals(List.of(source.indexOf("\"bad\""), source.indexOf("null"), source.indexOf("overloaded(true)")),
                findings.stream().map(f -> f.position().offset()).toList());
    }

    @Test void checksDirectAssignmentsReturnsArrayElementsAndLocalGenericFields() {
        String source = """
                type Box<T> = { items: T[] }
                let a: number = 1
                a = false
                function add(input: string): number { return "wrong" }
                add(42)
                const bad: Box<boolean> = {items:[false, true, 7]}
                function nested() {
                    type Box<T> = { items: number[] }
                    const fine: Box<boolean> = { items:[7] }
                }
                """;
        var findings = check(source, false);
        assertEquals(List.of(source.indexOf("false"), source.indexOf("\"wrong\""),
                        source.indexOf("42"), source.indexOf("7")),
                findings.stream().map(f -> f.position().offset()).toList());
    }

    @Test void checksAutomaticPropsInOrderWithoutAssumingSpreadsAreClosed() {
        String source = """
                type Props = {speed: number}
                function Label(props: Props) { return <label/> }
                const a = <Label speed="ok" {...dynamic}/>
                const b = <Label {...dynamic} speed="bad"/>
                const c = <Label/>
                const d = <dynamic.Label/>
                const e = <Label speed={1} key="key"/>
                """;
        var findings = check(source, true);
        assertEquals(2, findings.size(), findings.toString());
        assertEquals(source.indexOf("\"bad\""), findings.getFirst().position().offset());
        assertEquals(source.indexOf("<Label/>"), findings.getLast().position().offset());
    }

    @Test void schemaIsOptInBoundAndIndependentOfWarningMode() {
        String local = """
                interface Data { count: number }
                const Schema = {of<T>() {return 7}}
                const data = Schema.of<Data>()
                """;
        assertFalse(compile(local, false, true).code().contains("fromDescriptor"));
        String source = """
                import { Schema as S } from "nekojs:types"
                interface Data { count: number }
                function local(S: any) { return S.of<unknown>() }
                export const data = S.of<Data>()
                """;
        assertTrue(check(source, false).isEmpty());
        String code = compile(source, false, true).code();
        assertTrue(code.contains("S.of"), code);
        assertEquals(1, code.split("fromDescriptor", -1).length - 1, code);
        assertTrue(code.contains("\"count\""), code);
    }

    @Test void unusableSchemasFailAtPreparationButOrdinaryErasureRemainsAvailable() {
        for (String type : List.of("unknown", "any", "Remote", "T", "(() => void)", "Date", "Dynamic", "A")) {
            String source = """
                    import { Schema } from 'nekojs:types'
                    import type { Remote } from './missing'
                    enum Dynamic { First = getValue() }
                    type A = A
                    interface Data { value: %s }
                    """.formatted(type);
            assertDoesNotThrow(() -> compile(source, false, true), type);
            var error = assertThrows(NekoCompileException.class,
                    () -> compile(source + "Schema.of<Data>()", false, true), type);
            assertTrue(error.getMessage().contains("Schema.of requested at 6:"), error.getMessage());
        }
    }

    @Test void aConstArrowCanDescribeAComponentOrSimpleFunction() {
        String source = """
                const Row = (props: {speed: number}) => <label/>
                const f = (value: string): number => 3
                const tree = <Row speed="8"/>
                f(false)
                """;
        var findings = check(source, true);
        assertEquals(List.of(source.indexOf("\"8\""), source.indexOf("false")),
                findings.stream().map(f -> f.position().offset()).toList());
    }

    @Test void explicitRequestsDoNotFallThroughToAnErasedRuntimeCall() {
        for (String call : List.of("S.of()", "S.of<number>(3)", "S.of<number, boolean>()", "S?.of<number>()")) {
            String source = "import { Schema as S } from 'nekojs:types'\n" + call;
            var error = assertThrows(NekoCompileException.class, () -> compile(source, false, false), call);
            assertTrue(error.getMessage().contains("NEKO-1035"), error.getMessage());
            assertEquals(2, error.line());
            assertDoesNotThrow(() -> compile("const S = load()\n" + call, false, false));
        }
    }

    @Test void schemaGraphBudgetIsBoundedEvenForExpandingTypeArguments() {
        String source = """
                import { Schema } from 'nekojs:types'
                interface Pair<A, B> { next: Pair<[A,B], [A,B]> }
                Schema.of<Pair<number, string>>()
                """;
        var error = assertThrows(NekoCompileException.class, () -> compile(source, false, false));
        assertTrue(error.getMessage().contains("complexity limit"), error.getMessage());
    }

    @Test void deferredMethodsAndGenericShadowsDoNotInferAnImmediateReturnType() {
        var findings = check("""
                type T = number
                class API {
                    async get(): number { return "pending" }
                    *values(): number { return "last" }
                    id<T>(v: T): T { return "unknown" }
                }
                const helpers = {
                    async get(): number { return "pending" },
                    *values(): number { return "last" },
                    read(): number { return "wrong" }
                }
                """, false);
        assertEquals(1, findings.size(), findings.toString());
        assertEquals(9, findings.getFirst().position().line());
    }

    @Test void perFileWarningLimitDoesNotChangeTheEmittedModule() {
        var findings = check("let count: number = 0;\n" + "count = 'wrong';\n".repeat(50), false);
        assertEquals(20, findings.size());
        assertEquals(20, findings.getLast().position().line());
    }

    @Test void everyAlternativeOfAnUntaggedUnionMustBeRepresentable() {
        for (String shape : List.of("{a:string} | {b:number}",
                "{tag?:'a'} | {tag:'b'}", "{tag:'a'|'b'} | {tag:'b'|'c'}",
                "{tag:-0} | {tag:0}", "{tag:string} | {tag:'other'}")) {
            String declaration = "import { Schema } from 'nekojs:types'\ntype Data = " + shape + "\n";
            var result = compile(declaration + "Schema.of<Data>()", false, false);
            assertTrue(result.code().contains("\"kind\":\"union\""), shape);
        }
        for (String unsupported : List.of("string | unknown", "{a:string} | Date", "Record<symbol, number>",
                "Pick<{x:number}, 'missing'>", "`ore:${string}`", "[number, ...unknown[]]")) {
            String code = "import {Schema} from 'nekojs:types'\nSchema.of<" + unsupported + ">()";
            var failure = assertThrows(NekoCompileException.class, () -> compile(code, false, false), unsupported);
            assertTrue(failure.getMessage().contains("NEKO-1035"), failure.getMessage());
        }
    }

    @Test void primitiveNodesAreSharedAndRepeatedExplicitRequestsAreBounded() {
        var item = compile("""
                import {Schema} from 'nekojs:types'
                type Item = { price: number, amount: number, aliases: [string, string], tags: string[] }
                const schema = Schema.of<Item>()
                """, false, true).code();
        assertEquals(1, item.split("\"kind\":\"number\"", -1).length - 1, item);
        assertEquals(1, item.split("\"kind\":\"string\"", -1).length - 1, item);
        var source = "import {Schema} from 'nekojs:types'\ntype Label = '" + "x".repeat(65536) + "'\n"
                + "Schema.of<Label>()\n".repeat(66);
        var failure = assertThrows(NekoCompileException.class, () -> compile(source, false, false));
        assertTrue(failure.getMessage().contains("Schema output limit"), failure.getMessage());
        assertTrue(failure.line() >= 3 && failure.line() <= 68);
    }

    @Test void hoistedValuesKeepTheTypeEnvironmentOfTheirDeclaration() {
        String input = """
                type Port = number;
                function check() {
                    { type Port = string; var port: Port = "ok"; }
                    port = "still ok";
                    port = 12;
                }
                const a: -0 = 0, b: 0 = -0;
                const obj: { toString: () => string } = {};
                """;
        var issues = check(input, false);
        assertEquals(1, issues.size(), issues.toString());
        assertEquals(input.indexOf("12"), issues.getFirst().position().offset());
        assertTrue(issues.getFirst().message().contains("expects string"));
    }

    @Test void importedArrayCannotFallThroughToTheBuiltinSchema() {
        for (String form : List.of("import { Array }", "import type { Array }", "import Array")) {
            String code = "import { Schema } from 'nekojs:types'; " + form
                    + " from './addon'; export const check = Schema.of<Array<number>>();";
            var failure = assertThrows(NekoCompileException.class, () -> compile(code, false, false));
            assertTrue(failure.getMessage().contains("NEKO-1035"), failure::getMessage);
        }
    }

    @Test
    void jsxChildrenAndExplicitTypeArgumentsUseTheComponentSignature() {
        String source = """
                function Count<T>(props: {children: T}) { return <label/> }
                const a = <Count<number>>three</Count>
                const b = <Count<number>>{3}</Count>
                const c = <Count<number> children="four"/>
                const d = <Count<number[]>>{1}{2}</Count>
                Count<number>({ children: 'five' })
                """;
        for (var runtime : JsxRuntime.values()) {
            var options = new CompileOptions(runtime, true, CompileOptions.Purpose.USER_MODULE, true);
            var findings = EcmaDialect.TSX.compile(Path.of("count.tsx"), source, options).findings();
            assertEquals(3, findings.size(), findings.toString());
            assertTrue(findings.stream().allMatch(f -> f.message().contains("number")), findings.toString());
        }
        assertTrue(check("declare const enum Tags { A = 'label' } const node = <Tags.A/>", true).isEmpty());
        var failure = assertThrows(NekoCompileException.class, () -> check(
                "declare const enum Tags { A = 7 } const node = <Tags.A/>", true));
        assertTrue(failure.getMessage().contains("no runtime value"), failure.getMessage());
    }

}
