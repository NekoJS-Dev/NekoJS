package com.tkisor.nekojs.core.compiler;

import com.tkisor.nekojs.api.compiler.CompileOptions.JsxRuntime;
import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.api.compiler.NekoCompileException;
import com.tkisor.nekojs.api.compiler.ScriptCompileResult;
import com.tkisor.nekojs.core.compiler.ecma.EcmaDialect;
import com.tkisor.nekojs.core.plugin.ScriptCompilersPoint;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;

import static com.tkisor.nekojs.core.compiler.CompilerSemanticsTest.check;
import static org.junit.jupiter.api.Assertions.*;

class CompilerRobustnessTest {
    private static final String CLASSIC = """
            globalThis.__nekoJsxFactory = (type, props, ...body) => ({type, props, body});
            globalThis.__nekoJsxFragment = (...body) => body;
            """;

    private static String ts(String input) {
        return EcmaDialect.TYPESCRIPT.compile(Path.of("input.ts"), input, CompileOptions.DEFAULT).code();
    }

    private static String tsx(String input, boolean auto) {
        var options = auto ? CompileOptions.AUTOMATIC_JSX : CompileOptions.DEFAULT;
        return EcmaDialect.TSX.compile(Path.of("input.tsx"), input, options).code();
    }

    @Test void comparisonsInstantiationAndOptionalCallsStayDistinct() {
        check(ts("""
                const a = 3, b = 5, c = 7, d = 1
                const {type: other, as: key} = {type: b, as: a}
                const make = <T>(value: T): T => value
                const g = make<Map<string,Array<number>>>
                let count = 0
                function side(): number { count++; return 4 }
                let receiver: any = null
                const skipped = receiver?.<number>(side())
                const obj = {base: 7, method<T>(x: T) { return this.base + x }}
                const result = [a < b && c > (d), a < b > c, a as number + 1, other, key,
                  skipped, count, obj.method?.<number>(side()), count, g(9), c >> 1, c >>> 1]
                """), "[true,false,4,5,3,null,0,11,1,9,3,3]");
    }

    @Test void arrowDefaultInitializersUseTheValueGrammar() {
        check(ts("""
                let hit = 0
                if (true) /[}]/.test('}') && hit++
                const check = (p: RegExp = /[)]/, s: string = 'ok)'): boolean => p.test(s)
                const escaped = (p = /\\)\\}/, text = ')}') => p.test(text)
                const render = ({v = `n:${6 / 3 as number}`} = {}) => v
                const result = [check(), escaped(), render(), hit, 20 / 2 / 5]
                """), "[true,true,\"n:2\",1,2]");
        check(CLASSIC + tsx("""
                const Panel = 'Panel'
                const view = <T,>(n: T, child = <Panel<T> title={`(${n as T})`}>it&apos;s )</Panel>) => child
                const id = <T>(x: T) => x
                const result = [view(4).props.title, view(1).body[0], id(2)]
                """, false), "[\"(4)\",\"it's )\",2]");
    }

    @Test void genericsInNestedTypesDoNotStealComparisons() {
        check(ts("""
                type ElementOf<T> = T extends readonly (infer U)[] ? U : never
                type Rename<T> = { readonly [K in keyof T as `key${K & string}`]?: T[K] }
                type Ctor = abstract new <T>(name: T) => T
                interface Flags { ok?: boolean; check(x: any): x is string }
                function require(x: unknown): asserts x is number { }
                const x: ElementOf<number[]> = 4
                const result = [(x as number) < 6, x as number < 5, x satisfies number ? 1 : 2]
                """), "[true,true,1]");
    }

    @Test void automaticJsxPreservesYieldAndStopsAtTheFirstThrow() {
        String code = tsx("""
                function* view() {
                  return <box {...(yield 'before')} key={yield 'key'} {...(yield 'after')}>{yield 'child'}</box>
                }
                const it = view()
                const seen = [it.next().value, it.next({a:1}).value, it.next('k').value,
                    it.next({b:2}).value, it.next(5).value]
                const stops = []
                for (const stop of [0,1,2,3]) {
                  let i = 0
                  function step() { if (i++ === stop) throw 'stop'; return {value:i} }
                  try { <box {...step()} key={step()} {...step()}>{step()}</box> }
                  catch (e) { stops.push(i) }
                }
                JSON.stringify([seen,stops])
                """, true);
        try (var eval = CompilerExecutionAssertions.evalAutomatic(code, "const jsx = (type, props, key) => [type, props, key];")) {
            assertEquals("[[\"before\",\"key\",\"after\",\"child\",[\"box\",{\"a\":1,\"b\":2,\"children\":5},\"k\"]],[1,2,3,4]]",
                    eval.value().asString());
        }
    }

    @Test void classicFragmentAndExplicitKeyKeepTheFactoryProtocol() {
        check(CLASSIC + tsx("""
                const C = {Button: 1}
                const result = <><C.Button key={'tag'} flag {...{n:1}}>{...[2,3]}</C.Button><i /></>
                """, false), "[{\"type\":1,\"props\":{\"key\":\"tag\",\"flag\":true,\"n\":1},\"body\":[2,3]},"
                + "{\"type\":\"i\",\"props\":null,\"body\":[]}]");
    }

    @Test void invalidNumbersAndDecoratorsAreLocatedAtPreparation() {
        for (String number : List.of("0_1", "0b2", "0x_1", "1__2", "1e+", "0o9", "1.0n", "08n", "42abc")) {
            var error = assertThrows(NekoCompileException.class, () -> ts("// @ok\r\nlet n: number = " + number), number);
            assertEquals(2, error.line());
            assertEquals(17, error.column(), number);
        }
        check(ts("const result = ['@', /@/.test('@')] // @ok"), "[\"@\",true]");
        var decorator = assertThrows(NekoCompileException.class, () -> ts("/* @doc */\r@bad function f() {}"));
        assertEquals(2, decorator.line());
        assertEquals(1, decorator.column());
        assertThrows(NekoCompileException.class, () -> ts("function bad<T(x: T) {}"));
    }

    @Test void rejectNestedModuleSyntaxAndConflictingCjsWithAnAutomaticRuntime() {
        assertThrows(NekoCompileException.class, () -> ts("function f() { import type {X} from 'x'; }"));
        assertThrows(NekoCompileException.class, () -> ts("function f() { export const x = 1; }"));
        assertThrows(NekoCompileException.class, () -> tsx("exports.ui = <box/>", true));
        assertThrows(NekoCompileException.class, () -> tsx("module['exports'] = <box/>", true));
        assertDoesNotThrow(() -> tsx("function f(exports) { exports.ui = <box/> }", true));
        assertDoesNotThrow(() -> ts("namespace N { export const x = 1 }"));
    }

    @Test void deepInputsHaveBoundedWorkAndUsefulDiagnostics() {
        assertTimeoutPreemptively(Duration.ofSeconds(8), () -> {
            for (String input : List.of("(".repeat(4096) + "x" + ")".repeat(4096),
                    "const t: " + "Array<".repeat(4096) + "string" + ">".repeat(4096) + " = []",
                    "const x = " + "!".repeat(4096) + "true",
                    "const y = " + "<i>".repeat(4096) + "</i>".repeat(4096))) {
                var error = assertThrows(NekoCompileException.class, () -> tsx(input, false));
                assertEquals(1, error.line());
                assertTrue(error.column() > 0);
            }
        });
    }

    private record Sample(String extension, String path, String text, boolean automatic) {
        ScriptCompileResult compile() {
            var runtime = automatic ? JsxRuntime.AUTOMATIC : JsxRuntime.CLASSIC;
            var options = new CompileOptions(runtime, true, CompileOptions.Purpose.USER_MODULE, true);
            try {
                return ScriptCompilersPoint.bundled().capture(extension).compiler().compile(Path.of(path), text, options);
            } catch (Exception failure) {
                throw new AssertionError(path, failure);
            }
        }
    }

    @Test void concurrentSessionsCannotShareNamesTypesOrHelperRequests() throws Exception {
        var samples = List.of(
                new Sample(".ts", "first.ts", "const v: number = 'x'", false),
                new Sample(".ts", "second.ts", "namespace N { export let v = 1 }", false),
                new Sample(".tsx", "a.tsx", "const view = (jsx, orderedElement) => <p key={0}>{jsx}</p>", true),
                new Sample(".tsx", "b.tsx", "const view = <T,>(x:T) => <p>{x}</p>", false),
                new Sample(".jsx", "c.jsx", "const view = <><a/><b/></>", true),
                new Sample(".py", "a.py", "result = any(x for x in range(3))", false),
                new Sample(".py", "b.py", "__nekoLen = 5\nresult = len('🍊') + __nekoLen", false));
        var expected = samples.stream().map(Sample::compile).toList();
        try (var pool = Executors.newFixedThreadPool(8)) {
            var futures = new ArrayList<java.util.concurrent.Future<ScriptCompileResult>>();
            for (int i = 0; i < 224; i++) futures.add(pool.submit(samples.get(i % samples.size())::compile));
            for (int i = 0; i < futures.size(); i++) {
                assertEquals(expected.get(i % samples.size()), futures.get(i).get());
            }
        }
    }

    @Test void exportValidationWaitsForMergedDeclarationsAndSkipsReExports() {
        for (String source : List.of(
                "export { Data as Renamed }\ninterface Data {x:number}",
                "import type { Value as Data } from 'unused'\nexport { Data }",
                "import { type Data, x } from 'side'\nexport default Data",
                "namespace Data { export type Shape = number }\nexport { Data }")) {
            var failure = assertThrows(NekoCompileException.class, () -> ts(source), source);
            assertTrue(failure.getMessage().contains("export type"), failure.getMessage());
        }
        assertTrue(ts("interface Data {x: number}\nexport type {Data}").isBlank());
        assertTrue(ts("interface Data {x: number}\nexport {Data}\nconst Data = 3").contains("export {Data}"));
        assertTrue(ts("type Data = string\nexport {Data as Value} from './other'").contains("from './other'"));
    }

    @Test void ambientConstEnumsHaveNoRuntimeObjectAndCanBeShadowed() {
        String declaration = "declare const enum Flags { Active = 1 }";
        check(ts("const result=Flags.Active\n" + declaration), "1");
        var failure = assertThrows(NekoCompileException.class, () -> ts("const result=Flags\n" + declaration));
        assertEquals(1, failure.line());
        assertEquals(14, failure.column());
        assertTrue(failure.getMessage().contains("no runtime value"), failure.getMessage());
        check(ts(declaration + "\nfunction read(Flags: any) {return Flags.Active}\nconst result=read({Active:3})"), "3");
    }
}
