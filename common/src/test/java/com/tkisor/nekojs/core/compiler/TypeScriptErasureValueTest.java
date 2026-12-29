package com.tkisor.nekojs.core.compiler;

import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.core.compiler.ecma.EcmaDialect;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TypeScriptErasureValueTest {

    @Test
    void assertionsStopBeforeValueOperatorsAndOuterDelimiters() {
        for (String keyword : new String[]{"as", "satisfies"}) {
            String prefix = "const n = raw " + keyword + " number";
            for (String op : new String[]{"+", "-", "*", "/", "%", "**", "&&", "||", "??", "===", "!==", ">", "<"}) {
                check(prefix + " " + op + " 1;", "const n = raw " + op + " 1;");
            }
            check("const a = [raw " + keyword + " number];", "const a = [raw];");
            check(prefix + " ? yes : no;", "const n = raw ? yes : no;");
        }
    }

    @Test
    void assertionsKeepTypeOperatorsInsideTheirBounds() {
        check("const a = value as A[B] & C | undefined ?? fallback;", "const a = value ?? fallback;");
        check("const b = value as -1 | -2 + n;", "const b = value + n;");
        check("const c = value as T extends U ? X : Y && ok;", "const c = value && ok;");
        check("const d = value as Map<K, V[]> ?? fallback;", "const d = value ?? fallback;");
        check("const e = 计数 as number + 1;", "const e = 计数 + 1;");
        check("const f = value! as number + 1;", "const f = value + 1;");
        check("const g = raw as Map<K, V> - n;", "const g = raw - n;");
        check("const h = value as () => -1;", "const h = value;");
        check("const i = key as string in obj;", "const i = key in obj;");
        check("const j = value as unknown instanceof Box;", "const j = value instanceof Box;");
    }

    @Test
    void comparisonsAreNotGenericCalls() {
        for (String op : new String[]{"&&", "||", "??", "+", "/", "===", "!=="}) {
            String js = "const result = a < b " + op + " c > (d);";
            assertEquals(js, erase(js));
        }
        for (String js : new String[]{"if (a < b) fn(c > (d));", "const x = a < b ? left : c > (d);",
                "const x = a < b\nconst y = c > (d);"}) {
            assertEquals(js, erase(js));
        }
    }

    @Test
    void genericArrowInArrayLeavesTheElementAndBrackets() {
        String erased = erase("const ids = [<T,>(x:T) => x];");
        assertEquals("constids=[(x)=>x];", erased.replaceAll("\\s+", ""));
        CompilerExecutionAssertions.parse(erased);
        String js = "const ids = [a < b && c > (d)];";
        assertEquals(js, erase(js));
    }

    @Test
    void genericArrowInConditionalLeavesTheAlternateBranch() {
        String erased = erase("const id = p ? <T,>(v:T) => v : alt;");
        assertEquals("constid=p?(v)=>v:alt;", erased.replaceAll("\\s+", ""));
        CompilerExecutionAssertions.parse(erased);
        String js = "const id = p ? a < b && c > (d) : alt;";
        assertEquals(js, erase(js));
    }

    @Test
    void genericCallsAllowFunctionTypesCommentsAndLineBreaks() {
        check("const item = get<\n  string\n>(arg);", "const item = get(arg);");
        check("const fn = get<() => number>(f);", "const fn = get(f);");
        check("const num = get</* && > */ number>(n);", "const num = get(n);");
        check("const factory = makeBox<number>", "const factory = makeBox");
        check("const x = get<{[K in keyof T]-?: T[K]}>(v);", "const x = get(v);");
        check("const y = obj?.<T>(x);", "const y = obj?.(x);");
    }

    @Test
    void destructuredPropertyAliasesAndComputedKeysKeepTheirValues() {
        check("const { id: local }: Row = row;", "const { id: local } = row;");
        check("let { id: local = 3, nested: { name: user } } = row;",
                "let { id: local = 3, nested: { name: user } } = row;");
        check("var { [k]: local }: Row = row;", "var { [k]: local } = row;");
        check("const obj = { [k]: value };", "const obj = { [k]: value };");
        check("const [first, second]: Pair = row;", "const [first, second] = row;");
        check("function f({ id: local }: Row) { return local; }",
                "function f({ id: local }) { return local; }");
    }

    @Test
    void typeCanBeAValueNameOrAlias() {
        for (String js : new String[]{
                "import type from 'm'; const y = type;",
                "import { type as t } from 'm';",
                "export { type as t } from 'm';",
                "import { prototype as p } from 'm';",
                "import { value as type } from 'm';"
        }) {
            assertEquals(js, erase(js));
        }
        check("import { type as t, type Config as C, prototype as p } from 'm';",
                "import { type as t, prototype as p } from 'm';");
        check("import type, { type C, x } from 'm';", "import type, { x } from 'm';");
        check("import type { T }\n from 'm'; const x = 1;", "const x = 1;");
        check("import { type T } from 'm';", "import {} from 'm';");
    }

    private static void check(String source, String expected) {
        String erased = erase(source);
        assertEquals(expected.replaceAll("\\s+", ""), erased.replaceAll("\\s+", ""), source);
    }

    private static String erase(String source) {
        String erased = EcmaDialect.TYPESCRIPT.compile(Path.of("input.ts"), source, CompileOptions.DEFAULT).code();
        assertEquals(source.length(), erased.length(), source);
        for (int i = 0; i < source.length(); i++) {
            if (source.charAt(i) == '\n' || source.charAt(i) == '\r') {
                assertEquals(source.charAt(i), erased.charAt(i), source);
            }
        }
        return erased;
    }

    private static String lower(String source) {
        return EcmaDialect.TYPESCRIPT.compile(Path.of("lowered.ts"), source, CompileOptions.DEFAULT).code();
    }

    @Test void comparisonsAndContextualKeywordsPreserveSideEffects() {
        String js = lower("""
                let runs = 0, calls = 0;
                const declare = {}, ready = true;
                function run() { runs++; return Object; }
                declare
                run()
                declare instanceof run()
                const a: any = Object.assign(() => { calls++; return 99 }, {valueOf: () => 1});
                const b = 3;
                function id<T>(x:T){ return x }
                [a < b > !(ready), calls, runs, id<number> === id].join(",")
                """);
        try (var execution = CompilerExecutionAssertions.eval(js)) {
            assertEquals("true,0,2,true", execution.value().asString());
        }
    }

    @Test void erasingTypesPreservesStatementAndExpressionBoundaries() {
        String js = lower("""
                const records = []
                type Ignore = string
                [1,2].forEach(n=>records.push(n))
                const get = () => <{ms:number}>{ms:5}
                const f = (n:number):
                    number => n+1;
                function r(){return <
                  number> 7}
                try { throw <
                  number> 9 } catch(n){ records.push(n) }
                const a = 2 ** 3 as number ** 2, b = -2 satisfies number ** 2;
                const c = 1 + 2 as number * 3;
                [records.join(""),get().ms,f(3),r(),a,b,c].join(",")
                """);
        try (var execution = CompilerExecutionAssertions.eval(js)) {
            assertEquals("129,5,4,7,64,4,9", execution.value().asString());
        }
    }

    @Test void nestedInAndContextualTypeMembersHaveTheirOwnGrammar() {
        String js = lower("""
                type asserts = number;
                type Unpack<T> = T extends [infer N extends number] ? N : never;
                interface I { get "name"(): string; get [Symbol.toStringTag](): string }
                function check(n:asserts): asserts n is number {}
                function* ask() { return true ? yield : 9 }
                class Dict {
                    [key: string]: number;
                    "constructor"(public x: number) {}
                    declare
                    ping(){return this.x}
                }
                for (check('x' in {});false;) {}
                for ({key:'x' in {}};false;) {}
                for (true ? 'x' in {} : false;false;) {}
                const g=ask(); g.next(); new Dict(g.next(5).value).ping()
                """);
        try (var execution = CompilerExecutionAssertions.eval(js)) {
            assertEquals(5, execution.value().asInt());
        }
        for (String statement : new String[]{"import {type as}", "import {type as as Alias}", "export {type as as Alias}"}) {
            CompilerExecutionAssertions.parseModule(erase(statement + " from './defs';"));
        }
    }

    @Test void autoAccessorsKeepPrivateStorageAndEvaluateComputedNamesOnce() {
        String js = lower("""
                let calls = 0, __accessorKey = 'safe';
                function key() { calls++; return 'field' }
                class Example {
                    accessor n: number = 2
                    #__accessor = 10
                    accessor [key() as string]: number = this.n * 3
                    accessor #inner: number = 4
                    static accessor total: number = 5
                    accessor = 8
                    read(){return this.#inner + this.#__accessor}
                }
                class Child extends Example {}
                const a = new Example(), b = new Child();
                a.n = 3; b.field = 0; Child.total++;
                const d = Object.getOwnPropertyDescriptor(Example.prototype, "n");
                [a.n, b.n, Object.hasOwn(a, "n"), d.enumerable, !!d.get, !!d.set, a.field, b.field,
                 a.read(), a.accessor, calls, __accessorKey, Example.total, Child.total].join(",")
                """);
        try (var execution = CompilerExecutionAssertions.eval(js)) {
            assertEquals("3,2,false,false,true,true,6,0,14,8,1,safe,6,6", execution.value().asString());
        }
    }

    @Test void accessorAcrossALineBreakIsStillAFieldName() {
        String js = lower("""
                class C {
                    accessor
                    name = 'test'
                    accessor 'count': number
                }
                const c = new C();
                [Object.hasOwn(c, "accessor"), c.name, Object.hasOwn(c, 'count'), c.count === undefined].join(",")
                """);
        try (var execution = CompilerExecutionAssertions.eval(js)) {
            assertEquals("true,test,false,true", execution.value().asString());
        }
    }

}
