package com.tkisor.nekojs.core.compiler;

import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.api.compiler.NekoCompileException;
import com.tkisor.nekojs.core.compiler.ecma.EcmaDialect;
import com.tkisor.nekojs.core.compiler.python.PythonToJsCompiler;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/// Execute the language boundary cases in a restricted GraalJS context.
class CompilerSemanticsTest {
    private static final String CLASSIC = "globalThis.__nekoJsxFactory = (type, props) => props;\n";
    private static final String AUTO = """
            const jsx = (type, props, key) => ({ type, key: String(key), children: [props?.children] });
            """;

    @Test
    void templateSubstitutionsRetainTheirDialect() throws Exception {
        String declarations = "let calls = 0; function read(): unknown { calls++; return 'a' }\n";
        String template = "`Item ${read() as string}`";
        check(EcmaDialect.TYPESCRIPT.compile(Path.of("item.ts"), declarations
                + "const result = [" + template + ", calls]", CompileOptions.DEFAULT).code(), "[\"Item a\",1]");
        check(CLASSIC + EcmaDialect.TSX.compile(Path.of("item.tsx"), declarations
                + "const result = [<label text={" + template + "} />.text, calls]", CompileOptions.DEFAULT).code(), "[\"Item a\",1]");
    }

    @Test
    void namespaceMembersAreLiveAcrossWrites() throws Exception {
        check(EcmaDialect.TYPESCRIPT.compile(Path.of("counter.ts"), """
                namespace N {
                  export let x = 0
                  export function bump() { x++ }
                }
                N.bump()
                const a = N.x
                N.x = 5
                N.bump()
                const result = [a, N.x]
                """, CompileOptions.DEFAULT).code(), "[1,6]");
    }

    @Test
    void parameterPropertiesDefineFieldsBeforeSubsequentInitializers() throws Exception {
        check(EcmaDialect.TYPESCRIPT.compile(Path.of("keys.ts"), """
                class D {
                  constructor(public id: number) {}
                  keys = Object.keys(this)
                }
                const result = new D(3).keys
                """, CompileOptions.DEFAULT).code(), "[\"id\"]");
    }

    @Test
    void keyRunsBeforeChildren() throws Exception {
        String code = EcmaDialect.JSX.compile(Path.of("view.jsx"), """
                let i = 0
                const v = <label key={i++}>{i++}</label>
                JSON.stringify([v.key, v.children[0], i])
                """, CompileOptions.AUTOMATIC_JSX).code();
        try (var evaluation = CompilerExecutionAssertions.evalAutomatic(code, AUTO)) {
            assertEquals("[\"0\",1,2]", evaluation.value().asString());
        }
    }

    @Test
    void liveExportsSurviveReopeningShadowsAndDestructuring() throws Exception {
        check(EcmaDialect.TYPESCRIPT.compile(Path.of("scope.ts"), """
                class Store { static tag = "class" }
                namespace Store {
                  const secret = 7
                  export let x = 1, y = x + 1
                  export function bump(Store: number, x2: number) {
                    x += Store
                    ;({y} = {y: x2})
                    return {x,y,secret}
                  }
                  export function identity(x: number) { return x }
                  export namespace Nested { export let k = 4 }
                }
                namespace Store {
                  export function next(Store: number) { return x + Store }
                  export namespace Nested { export function change() { k++ } }
                }
                Store.Nested.change()
                const initial = Store.y
                Store.x = 10
                const result = [Store.tag, initial, Store.bump(3, 9), Store.x, Store.y, Store.next(2),
                    Store.identity(4), Store.Nested.k, "secret" in Store]
                """, CompileOptions.DEFAULT).code(), "[\"class\",2,{\"x\":13,\"y\":9,\"secret\":7},13,9,15,4,5,false]");
    }

    @Test
    void enumMembersReadEarlierValuesOnlyAndRespectFunctionBindings() throws Exception {
        check(EcmaDialect.TYPESCRIPT.compile(Path.of("flags.ts"), """
                let calls = 0
                const later = 8
                enum F {
                  A = 1, B = 2, Both = A | B, Next,
                  Copy = later, later = 5, Read = ((F: number) => F + A)(3),
                  Value = (++calls, 10), After,
                  Text = "manual", Alias = Text
                }
                const result = [F.Both, F.Next, F.Copy, F.Read, F.After, F[11], F.Alias, F.manual, calls]
                """, CompileOptions.DEFAULT).code(), "[3,4,8,4,11,\"After\",\"manual\",null,1]");
    }

    @Test
    void constructorInitializationRespectsDirectivesAndNestedClasses() throws Exception {
        check(EcmaDialect.TYPESCRIPT.compile(Path.of("derived.ts"), """
                const trace: string[] = []
                class Base {
                  constructor(public first: number) {
                    "use strict"
                    trace.push("base" + this.first)
                  }
                  set next(value: number) { trace.push("setter") }
                }
                class Child extends Base {
                  constructor(public next: number = 2) {
                    class Other extends Base { constructor() { super(0) } }
                    super(next + 1)
                    trace.push("child" + this.next)
                  }
                  keys = Object.keys(this)
                }
                const child = new Child()
                const result = [trace, child.keys]
                """, CompileOptions.DEFAULT).code(), "[[\"base3\",\"child2\"],[\"first\",\"next\"]]");
        for (String invalid : new String[]{"", "if (x) super()", "super(); super()", "return super()"}) {
            var failure = assertThrows(NekoCompileException.class, () ->
                    EcmaDialect.TYPESCRIPT.compile(Path.of("invalid.ts"),
                            "class C extends B { constructor(public x: number) {" + invalid + "} }", CompileOptions.DEFAULT).code());
            assertTrue(failure.getMessage().contains("super()"), failure.getMessage());
        }
    }

    @Test
    void initialStringExpressionAndNamespacedComponentsKeepTheirMeaning() throws Exception {
        String classic = "globalThis.__nekoJsxFactory = (type, props) => type(props);\n";
        check(classic + EcmaDialect.TSX.compile(Path.of("expressions.tsx"), """
                'prefix' as string
                namespace UI {
                  export let View = (props: any) => props.label
                  export function render(UI: unknown) { return <View label="a"/> }
                }
                UI.View = (props: any) => props.label + "b"
                const result = UI.render(1)
                """, CompileOptions.DEFAULT).code(), "\"ab\"");
        String code = EcmaDialect.TSX.compile(Path.of("start.tsx"),
                "'text' + <label/>.type", CompileOptions.AUTOMATIC_JSX).code();
        try (var evaluation = CompilerExecutionAssertions.evalAutomatic(code, AUTO)) {
            assertEquals("textlabel", evaluation.value().asString());
        }
    }

    @Test
    void pythonDictionaryMerge() throws Exception {
        python("a = {'a': 1}\nb = {'b': 2}\nresult = [a | b, a, b]", "[{\"a\":1,\"b\":2},{\"a\":1},{\"b\":2}]");
    }

    @Test
    void pythonStringIndicesUseCodePoints() throws Exception {
        python("result = [len('🍊'), '🍊x'[1]]", "[1,\"x\"]");
    }

    @Test
    void pythonListEquality() throws Exception {
        python("result = [1, 2] == [1, 2]", "true");
    }

    @Test
    void defaultsChainsAndFloorDivisionKeepTheirSemantics() throws Exception {
        python("""
                def bag(xs=[]):
                    xs.append(1)
                    return len(xs)
                result = [bag(), bag()]
                """, "[1,2]");
        python("""
                trace = []
                def mark(n):
                    trace.append(n)
                    return n
                result = [mark(3) < mark(2) < mark(7), trace]
                """, "[false,[3,2]]");
        python("result = [-7//3, -7%3, [] or 9, [] and 2]", "[-3,2,9,[]]");
    }

    static void python(String source, String expected) throws Exception {
        String code = PythonToJsCompiler.compile(Path.of("input.py"), source + "\n", CompileOptions.DEFAULT).code();
        check(code.replaceFirst("\\nexport \\{[^}]*};\\s*$", ""), expected);
    }

    static void check(String code, String expected) {
        try (var evaluation = CompilerExecutionAssertions.eval(code + "\n;JSON.stringify(result)")) {
            assertEquals(expected, evaluation.value().asString(), code);
        }
    }

    @Test
    void parameterFieldsPrecedeEarlierInitializersButValuesWaitForSuper() throws Exception {
        check(EcmaDialect.TYPESCRIPT.compile(Path.of("fields.ts"), """
                const trace: string[] = []
                class Base {
                  base = trace.push("base")
                  constructor(value: number) { trace.push("ctor" + value) }
                  set id(value: number) { throw Error("inherited setter") }
                }
                class Child extends Base {
                  seen = [Object.keys(this), this.id === undefined, trace.push("field")]
                  constructor(public id: number = 3, readonly label = "x") {
                    super(id)
                    trace.push("body" + this.id)
                  }
                  tail = true
                }
                const c = new Child()
                const result = [trace, c.seen, Object.keys(c), c.label]
                """, CompileOptions.DEFAULT).code(), """
                [["base","ctor3","field","body3"],[["base","id","label"],true,3],["base","id","label","seen","tail"],"x"]""");
    }
}
