package com.tkisor.nekojs.core.compiler;

import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.api.compiler.NekoCompileException;
import com.tkisor.nekojs.api.module.ModuleContract;
import com.tkisor.nekojs.api.module.ModuleIndex;
import com.tkisor.nekojs.api.module.ScriptModule;
import com.tkisor.nekojs.core.compiler.ecma.EcmaDialect;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class EcmaSupportTest {
    private static final Path TS = Path.of("features.ts");

    private static String ts(String source) {
        return EcmaDialect.TYPESCRIPT.compile(TS, source, CompileOptions.DEFAULT).code();
    }

    private static void result(String expected, String source) {
        String code = ts(source);
        try (var evaluation = CompilerExecutionAssertions.eval(code)) {
            assertEquals(expected, evaluation.value().toString(), code);
        }
    }

    private static void diagnostics(String source, int... lines) {
        for (var mode : CompileOptions.JsxRuntime.values()) {
            var options = new CompileOptions(mode, true, CompileOptions.Purpose.USER_MODULE, true);
            var checked = EcmaDialect.TSX.compile(Path.of("features.tsx"), source, options);
            var plain = EcmaDialect.TSX.compile(Path.of("features.tsx"), source,
                    new CompileOptions(mode, true, CompileOptions.Purpose.USER_MODULE, false));
            assertEquals(plain.code(), checked.code());
            assertEquals(plain.sourceMap(), checked.sourceMap());
            assertArrayEquals(lines, checked.findings().stream().mapToInt(f -> f.position().line() + 1).toArray(),
                    checked.findings().toString());
            for (var finding : checked.findings()) assertEquals("local-type", finding.kind());
        }
    }

    @Test void distinguishesArityOverloadsAndGenericConstraintsFromUnknownCalls() {
        diagnostics("""
                function cost(n: number, label?: string, enabled = true, ...rest: number[]) {}
                cost()
                cost(1); cost(...dynamic); cost(2, 'x', false, 3)
                cost(1, 'x', false, 'bad')
                function mode(x: 'slow'): void
                function mode(x: 'fast'): void
                function mode(x: string) {}
                mode("slow"); mode(dynamic)
                mode("other")
                function narrow<T extends number>(x: T) {}
                narrow('bad')
                narrow(1, 2)
                narrow(...dynamic)
                """, 2, 4, 9, 11, 12);
    }

    @Test void appliesMappedTypesStrictNullsAndScopedTypeGuards() {
        diagnostics("""
                type Copy<T> = { [P in keyof T]: T[P] }
                type Patch<T> = { [P in keyof T]?: T[P] }
                type Options = {name: string}
                const a: Copy<Options> = {name: 4}
                const b: Patch<Options> = {}
                const c: Patch<Options> = {name: null}
                const d: string | null = null
                const valid: Record<string, number> = { a: 1, b: 2 }
                const invalid: Record<string, number> = { a: 1, b: false }
                function use(x:string | number) {
                    if (typeof x === 'string') return x.toFixed(2)
                    if (typeof x === 'number') { x.toFixed(2); { const x = 'ok'; x.trim() } }
                    if (typeof x !== 'number') {} else x.toUpperCase()
                    x.toFixed(2)
                }
                """, 4, 6, 9, 11, 13);
    }

    @Test void checksComponentsAndRuntimeContractsWithoutGuessingUnknownFactories() {
        diagnostics("""
                function Need({n}: {n: number}) { return <label/> }
                const Kit = {Need}
                const a = <Need n="bad"/>
                const b = <Kit.Need/>
                const c = <item/>
                const d = <div/>
                const valid = <Kit.Need n={2}/>
                const validItem = <item item="minecraft:stone" count={1}/>
                const badCount = <item item="minecraft:dirt" count="two"/>
                const unknown = <item {...data}/>
                const NoProps = () => <panel/>
                const tree = <NoProps/>
                """, 3, 4, 5, 6, 9);
        diagnostics("/* @jsxRuntime classic @jsx h */ const a = <div/>");
        diagnostics("/* @jsxRuntime automatic @jsxImportSource other */ const a = <div/>");
        diagnostics("function Need(p: {n:number}){}; const Kit = {Need}; Kit.Need = someFn; const a = <Kit.Need/>");
        diagnostics("const a = <panel style={{color: 'red'}}/>; const b = <column data-id='ok'/>", 1);
    }

    @Test void validatesTupleArityVariadicTailsAndExplicitBounds() {
        diagnostics("""
                type Data = [number, string?, ...boolean[]]
                const valid: Data = [1]
                const dynamic: Data = [...input]
                const bad: Data = [1, 'a', 2]
                function f(...args: [number, string?]) {}
                f()
                f(1, 'ok'); f(...dynamic)
                f(1, 'ok', true)
                function id<T extends number>(x:T) {}
                id<string>('a')
                const maybe: string | undefined = null
                """, 4, 6, 8, 10, 11);
    }

    @Test void automaticRuntimeCanPublishItsOwnIntrinsicPropsThroughTheModuleCatalog() {
        var api = EcmaDialect.TYPESCRIPT.describe(TS, """
                export interface Props { count: number }
                export interface IntrinsicElements { spark: Props }
                """, CompileOptions.DEFAULT);
        var module = new ModuleContract("addon/jsx-runtime", List.of(), "runtime.ts", "nekojs:typescript",
                ScriptModule.Format.COMMON_JS, api, Map.of());
        var options = new CompileOptions(CompileOptions.JsxRuntime.AUTOMATIC, true,
                CompileOptions.Purpose.USER_MODULE, true, ModuleIndex.of(List.of(module)));
        var result = EcmaDialect.TSX.compile(Path.of("item.tsx"), """
                /** @jsxImportSource addon */
                const fine = <spark count={2}/>;
                const bad = <spark count="two"/>;
                const unknown = <panel/>;
                """, options);
        assertEquals(List.of(3, 4), result.findings().stream().map(f -> f.position().line() + 1).toList());
    }

    @Test void decodesArbitraryLeadingZerosInRangeAndRejectsRawTextDelimiters() {
        var code = EcmaDialect.JSX.compile(Path.of("test.jsx"),
                "const v = <label text='&#x00001F680;'>&#00000000128640;&#123456789123456789;</label>",
                CompileOptions.DEFAULT).code();
        assertTrue(code.contains("\\ud83d\\ude80"), code);
        assertTrue(code.contains("&#123456789123456789;"), code);
        for (String source : List.of("<label>></label>", "<label>}</label>")) {
            assertThrows(NekoCompileException.class,
                    () -> EcmaDialect.TSX.compile(TS, source, CompileOptions.DEFAULT));
        }
    }

    @Test void supportsParenthesizedSuperStaticEnumKeysAndQualifiedAliases() {
        result("7", """
                namespace M { export enum K { [`Ready`] = 7 } }
                import Alias = M.K
                class Parent {}
                class Child extends Parent { constructor(public n: number) { (super()); } }
                new Child(Alias.Ready).n
                """);
        assertThrows(NekoCompileException.class, () -> ts("enum E { [`X${name}`] = 1 }"));
    }

    @Test void inlinesOnlyStaticallyKnownAmbientEnumReadsAndStringTags() {
        result("17:18:34", """
                declare const enum Flags { A=17, B, C=A<<1 }
                [Flags.A, Flags['B'], Flags.C].join(':')
                """);
        for (var expr : List.of("E", "E[unknown]", "E.Missing", "E.X = 1")) {
            assertThrows(NekoCompileException.class, () -> ts("declare const enum E { X=1 } " + expr));
        }
        for (var mode : List.of(CompileOptions.DEFAULT, CompileOptions.AUTOMATIC_JSX)) {
            var code = EcmaDialect.TSX.compile(TS, """
                    declare const enum Elements { Row='label' }
                    const view = <Elements.Row/>;
                    """, mode).code();
            assertTrue(code.contains("'label'"), code);
            assertFalse(code.contains("Elements.Row"), code);
        }
    }

    @Test void emitsCommonJsForAssignmentModulesAndDescribesTheResult() {
        var options = new CompileOptions(CompileOptions.JsxRuntime.CLASSIC, false,
                CompileOptions.Purpose.USER_MODULE, true);
        String source = "import lib = require('fixture'); const answer = {value: 42}; export = answer;";
        var output = EcmaDialect.TYPESCRIPT.compile(TS, source, options);
        assertFalse(output.esModule());
        assertFalse(EcmaDialect.TYPESCRIPT.compile(TS,
                "import type {X} from 'types'; import lib = require('fixture'); lib.run();",
                CompileOptions.DEFAULT).esModule());
        try (var eval = CompilerExecutionAssertions.eval(
                "const module={},require=id=>id;" + output.code() + "module.exports.value")) {
            assertEquals(42, eval.value().asInt());
        }
        assertTrue(EcmaDialect.TYPESCRIPT.describe(TS, source, options).values().stream()
                .anyMatch(e -> e.name().equals("value")));
        assertThrows(NekoCompileException.class, () -> ts("export const a=1; export = a;"));
    }

    @Test void disposesInReverseOrderOnReturnBreakAndGeneratorClose() {
        result("body,b,a,loop,done,held", """
                const log: string[] = [];
                const resource = (id: string) => ({id, [Symbol.dispose]() { log.push(this.id) }});
                function run() {
                    "use strict";
                    using first = resource('a'), second = resource('b');
                    log.push('body');
                    return second.id;
                }
                run();
                for (;;) { using item = resource('loop'); break; }
                function* hold() { using value = resource("held"); yield value; }
                const it = hold(); it.next(); log.push("done"); it.return();
                log.join(',')
                """);
    }

    @Test void acquisitionAndDisposalFailuresAreChainedWithoutLosingTheBodyError() {
        result("SuppressedError:close:body:1", """
                let count = 0, message;
                try {
                    using first = { [Symbol.dispose]() { count++; throw 'close' } };
                    using ignored = null;
                    using second = (() => {throw 'body'})();
                } catch (error) {
                    message = [error.name, error.error, error.suppressed, count].join(':');
                }
                message
                """);
        assertThrows(NekoCompileException.class, () -> ts("function f(){ await using x = make(); }"));
        assertThrows(NekoCompileException.class, () -> ts("if (test) using x = make();"));
    }

    @Test void aForOfResourceIsReleasedBeforeTheNextIteration() {
        result("1,2,body,3,exit", """
                const log = [];
                const r = n => ({n, [Symbol.dispose]() { log.push(n); }});
                for (using item of [r(1), r(2), r(99)]) {
                    if (item.n === 1) continue;
                    break;
                }
                for (using keep = r(3); true;) { log.push('body'); break; }
                log.push('exit');
                log.join(',')
                """);
    }

    @Test void asyncDisposalAwaitsEachResourceAndSupportsModuleResults() {
        var code = ts("""
                const seen = [];
                async function go() {
                    await using a = { [Symbol.dispose]() { seen.push(1) } };
                    await using b = { async [Symbol.asyncDispose]() { await 0; seen.push(2) } };
                    return 3;
                }
                go().then(v => seen.push(v));
                seen
                """);
        try (var evaluation = CompilerExecutionAssertions.eval(code)) {
            assertArrayEquals(new int[]{2, 1, 3}, evaluation.value().as(int[].class));
        }
        CompilerExecutionAssertions.parseModule(ts("""
                import { open } from 'm';
                using sync = open();
                await using asyncValue = open();
                export const count = sync.count;
                export default asyncValue.value;
                """));
    }

    @Test void evaluatesDecoratorsOnceAndRunsInitializersInClassOrder() {
        result("outer,inner,method,inner Item,outer Item,static,class,before,field,after,22", """
                const log: string[] = [];
                function named(tag: string) {
                    log.push(tag);
                    return (value, context) => { log.push(tag + " " + context.name) };
                }
                function init(value, context) {
                    context.addInitializer(() => log.push("class"));
                }
                function wrap(value, context) {
                    log.push(context.kind);
                    context.addInitializer(function() { log.push("before") });
                    return function() { return value.call(this) + 2 };
                }
                function twice(_, context) {
                    context.addInitializer(() => log.push("after"));
                    return (value: number) => { log.push("field"); return value * 2 };
                }
                @init @named('outer') @named('inner') class Item {
                    static { log.push('static') }
                    @twice count: number = 10
                    @wrap getCount(): number { return this.count }
                }
                log.push(new Item().getCount());
                log.join(',')
                """);
    }

    @Test void handlesDecoratedAccessorsClassExpressionsInheritanceAndExports() {
        result("4:9", """
                const __members = 1, __decorate = 2;
                const twice = ({get, set}) => ({init: x => x * 2});
                const plus = fn => function() { return fn.call(this) + 1 };
                class Base { read() { return __members + __decorate } }
                const C = @((value, context) => value) class extends Base {
                    @twice accessor n: number = 4;
                    @plus get value() { return this.n }
                    @plus read() { return super.read() }
                };
                const c = new C();
                c.read() + ":" + c.value
                """);
        for (String declaration : List.of("@d export class C {}", "export @d class C {}",
                "export default @d class C {}", "@d export default class {}")) {
            CompilerExecutionAssertions.parseModule(ts(declaration));
        }
    }

    @Test void helperNamesAndGlobalsRemainIndependentOfUserBindings() {
        result("6", """
                const globalThis = {}, __resources = 1, __resourceScope = 2;
                let n = 0;
                @((type) => type) class Task {
                    [Symbol.dispose]() { n += __resources + __resourceScope }
                }
                { using x = new Task(), y = new Task(); }
                n
                """);
    }
}
