package com.tkisor.nekojs.core.compiler;

import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.core.compiler.ecma.EcmaDialect;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Checks TypeScript erasure and the JavaScript it preserves. Selected cases also
/// parse or evaluate the output in a restricted GraalJS Context.
class TypeScriptFrontendTest {

    @Test
    void erasesTypeAliasContinuingPastObjectBody() {
        // `type A = { .. } | B` (and `{ .. }[]`): after the matched body the union arm is
        // still part of the declaration; leftover `|` makes the erased output a SyntaxError
        // (regression from jsx-runtime's NekoUiCrop).
        String src = """
            type Crop = { x: number; y: number } | readonly [number, number, number, number]
            type List = { id: number }[]
            const value = 1
            """;
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"), src, CompileOptions.DEFAULT).code();
        assertFalse(out.contains("|"), out);
        assertFalse(out.contains("readonly"), out);
        assertFalse(out.contains("number"), out);
        assertTrue(out.contains("const value = 1"), out);
    }

    @Test
    void erasesClassMemberVisibilityModifiers() {
        String src = """
            class Foo {
              private x: number = 1;
              public readonly y: string = 'a';
              protected z: boolean = false;
              static count: number = 0;
              constructor(public name: string) {}
              greet(): string { return this.name }
            }
            """;
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"), src, CompileOptions.DEFAULT).code();
        assertFalse(out.contains("private"), out);
        assertFalse(out.contains("protected"), out);
        assertFalse(out.contains("readonly"), out);
        assertFalse(out.contains("public"), out);
        assertTrue(out.contains("static count"), out);
        assertTrue(out.contains("greet"), out);
        assertTrue(out.contains("constructor"), out);
    }

    @Test
    void preservesStaticAndInstanceMethods() {
        String src = """
            class EE {
              static defaultMaxListeners: number = 10;
              private _events: Record<string, Function> = {};
              on(name: string, fn: () => void): this { return this }
              static listenerCount(e: EE, name: string): number { return 0 }
            }
            """;
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"), src, CompileOptions.DEFAULT).code();
        assertTrue(out.contains("static defaultMaxListeners"), out);
        assertTrue(out.contains("static listenerCount"), out);
        assertTrue(out.contains("on"), out);
       // The private field modifier is erased; the field name _events stays
       assertTrue(out.contains("_events"), out);
       assertFalse(out.contains("private"), out);
   }

    @Test
    void erasesTernaryAfterParenAndAs() {
        // The : of the ternary follows ) (a call closing) or an as expression, so it is not taken
        // for a type annotation; as Type is erased
        String src = "const p = typeof f === 'function' ? (f as Promise<unknown>) : f\n" +
            "const r = k === 'string' ? v as string : undefined";
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"), src, CompileOptions.DEFAULT).code();
        // The false branch of the ternary is kept (: f / : undefined)
        assertTrue(out.contains(": undefined"), out);
        // as expressions are erased
        assertFalse(out.contains("as Promise"), out);
        assertFalse(out.contains("as string"), out);
    }

    @Test
    void asDoesNotConsumeClosingBrace() {
        // The } after as Type must be kept because it closes the function body; typeExpressionEnd
        // must not read past it
        String src = "const f = function (n: number): number { return wrap(n) as number }\n" +
            "const g = function (s: string): string { return s as string }";
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"), src, CompileOptions.DEFAULT).code();
        long braces = out.chars().filter(c -> c == '}').count();
        assertEquals(2, braces, "两个函数体闭合 } 都保留: " + out);
        assertFalse(out.contains("as number"), out);
        assertFalse(out.contains("as string"), out);
    }

    @Test
    void erasesParamsInArrowIife() {
        // In the arrow IIFE (() => { function f(a: T, b: U): R {} }) the { after => starts a
        // function body, not an object literal, so the second parameter b: must not be taken for an
        // object property and left unerased
        String src = "const g = (() => { function add(a: number, b: number): number { return a + b } return add })()";
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"), src, CompileOptions.DEFAULT).code();
        // Both parameter annotations and the return type are erased (the eraser keeps length by
        // replacing with spaces, so compact formatting is not required)
        assertFalse(out.contains(": number"), out);
        assertTrue(out.contains("function add(a"), out);
        assertTrue(out.contains(", b"), out);
        assertTrue(out.contains("return a + b"), out);
    }

    @Test
    void erasesOptionalParamsAndPreservesTernary() {
        String src = "function f(a: number, b?: string): boolean { return b ? true : false }\n" +
            "const g = (n: number): string => (n > 0 ? 'pos' : 'neg')";
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"), src, CompileOptions.DEFAULT).code();
        // The optional parameter marker ?: is erased
        assertFalse(out.contains("b?"), out);
        assertFalse(out.contains("?: string"), out);
        // The ternary : is kept
        assertTrue(out.contains("b ? true : false"), out);
        assertTrue(out.contains("n > 0 ? 'pos' : 'neg'"), out);
    }

    @Test
    void preservesDoubleBangAfterStatementKeywords() {
        // After keywords such as return and typeof, `!!` is a logical not, not a non-null
        // assertion; erasing it to a single ! would invert the logic
        String src = "function f(x: unknown): boolean { return !!x }\n" +
            "function g(x: unknown): string { return typeof !!x }";
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"), src, CompileOptions.DEFAULT).code();
        assertTrue(out.contains("return !!x"), out);
        assertTrue(out.contains("typeof !!x"), out);
        // A real non-null assertion is still erased
        String assertion = "const v = a!.b;";
        String erased = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"), assertion, CompileOptions.DEFAULT).code();
        assertFalse(erased.contains("a!."), erased);
    }

    @Test
    void erasesObjectLiteralMethodShorthandParams() {
        // The annotation on the 2nd and later parameters of a method shorthand must not be taken
        // for a property colon by objectLiteralPropertyColon and left behind
        String src = "const o = { m(a: string, b: number, c?: boolean): void { return null } }";
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"), src, CompileOptions.DEFAULT).code();
        String flat = out.replaceAll("\\s+", " ");
        assertTrue(flat.contains("m(a , b , c ) { return null }"), out);
        assertFalse(out.contains("b: number"), out);
        assertFalse(out.contains("c?"), out);
    }

    @Test
    void objectLiteralPropertyColonsSurviveMethodShorthandFix() {
        // Property values, parentheses in strings, class methods and arrow bodies are unaffected by the
        // method-shorthand fix
        String src = "const keep = { a: 1, b: 2, c: '(' }\n" +
            "const keepCall = { k: f('('), v: 2 }\n" +
            "const keepFn = { m(a: string) { return a } , n: 3 }\n" +
            "class C { m(a: string, b: number): void {} }";
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"), src, CompileOptions.DEFAULT).code();
        assertTrue(out.contains("a: 1, b: 2, c: '('"), out);
        assertTrue(out.contains("f('('), v: 2"), out);
        assertTrue(out.contains("n: 3"), out);
        assertFalse(out.contains("a: string"), out);
        assertFalse(out.contains("b: number"), out);
    }

    @Test
    void erasesBareOptionalParams() {
        // A bare optional parameter `b?` with no `: T` annotation must lose its `?`; a leftover `?` is a
        // syntax error
        String src = "function f(a, b?) {}\n" +
            "const g = (x?, y) => x\n" +
            "const o = { m(a?) { return a } }";
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"), src, CompileOptions.DEFAULT).code();
        assertFalse(out.contains("b?"), out);
        assertFalse(out.contains("x?"), out);
        assertFalse(out.contains("a?"), out);
        String flat = out.replaceAll("\\s+", " ");
        assertTrue(flat.contains("function f(a, b )"), out);
        // The ternary, optional chaining and nullish coalescing are unaffected
        String keep = "const t = x ? y : z\nconst o2 = a?.b ?? c";
        String kept = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"), keep, CompileOptions.DEFAULT).code();
        assertTrue(kept.contains("x ? y : z"), kept);
        assertTrue(kept.contains("a?.b ?? c"), kept);
    }

    @Test
    void namespaceInNestedScopeCompiles() {
        // A namespace inside an arrow function body: the transform must declare `var` up front, otherwise
        // (name||(name={})) throws ReferenceError in strict mode
        String src = "const f = () => { namespace g { export const x = 1 } return g.x }";
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"), src, CompileOptions.DEFAULT).code();
        assertTrue(out.contains("var g"), "namespace 转换须前置 var 声明: " + out);
        assertFalse(out.contains("namespace g"), "namespace 关键字须被转换: " + out);
    }

    @Test
    void erasesGenericArrowFunctionTypeParameters() {
        // Generic arrow <T>(x: T) => T: <T> must be erased even when the preceding character is =,
        // otherwise GraalJS rejects the leftover <T>
        String src = "const id = <T>(x: T): T => x";
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"), src, CompileOptions.DEFAULT).code();
        assertFalse(out.contains("<T>"), "泛型箭头的 <T> 须擦除: " + out);
        assertFalse(out.contains(": T"), "参数与返回类型注解须擦除: " + out);
        assertTrue(out.contains("(x"), "参数名保留: " + out);
        assertTrue(out.contains("=> x"), "箭头体保留: " + out);
    }

    @Test
    void erasesGenericArrowInCallArgument() {
        // A generic arrow passed as a call argument: foo(<T>(x: T) => x) must also have <T> erased
        String src = "const r = wrap(<U>(y: U): U => y)";
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"), src, CompileOptions.DEFAULT).code();
        assertFalse(out.contains("<U>"), "泛型箭头 <U> 须擦除: " + out);
        assertTrue(out.contains("(y"), "参数名保留: " + out);
    }

    @Test
    void doesNotMisinterpretComparisonAsGenericArgs() {
        // The comparison before the ternary is not a generic argument list.
        String src = "const ok = arr[i] > 0 ? pos : neg";
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"), src, CompileOptions.DEFAULT).code();
        assertTrue(out.contains("> 0"), "比较 > 0 须保留（不被当泛型右尖括号）: " + out);
        assertTrue(out.contains("? pos : neg"), "三元保留: " + out);
    }

    @Test
    void preservesInlineTypeImport() {
        // TS 4.5+ inline type modifier: import { real, type T } from 'x'
        // Only type T is erased; real and the whole import statement stay
        String src = "import { real, type T } from 'mod'";
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"), src, CompileOptions.DEFAULT).code();
        assertTrue(out.contains("real"), "内联 import 的运行时绑定 real 须保留: " + out);
        assertTrue(out.contains("from"), "import ... from 须保留: " + out);
        assertFalse(out.contains("type T"), "内联 type T 须擦除: " + out);
    }

    @Test
    void preservesMixedValueAndTypeInlineImport() {
        // Several value bindings plus several inline types: import { a, b, type X, type Y } from 'm'
        String src = "import { a, b, type X, type Y } from 'm'";
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"), src, CompileOptions.DEFAULT).code();
        assertTrue(out.contains("a"), "值绑定 a 须保留: " + out);
        assertTrue(out.contains("b"), "值绑定 b 须保留: " + out);
        assertFalse(out.contains("type X"), "内联 type X 须擦除: " + out);
        assertFalse(out.contains("type Y"), "内联 type Y 须擦除: " + out);
    }

    @Test
    void erasesWholeImportTypeStatement() {
        // A pure import type { T }, where the whole statement is a type import, is still removed entirely
        String src = "import type { T } from 'mod'\nconst x = 1";
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"), src, CompileOptions.DEFAULT).code();
        assertFalse(out.contains("import type"), "纯 import type 整条须擦除: " + out);
        assertFalse(out.contains("from 'mod'"), "纯 import type 的 from 须擦除: " + out);
        assertTrue(out.contains("const x = 1"), "后续语句保留: " + out);
    }

    @Test
    void enumNumericAutoIncrementFromExplicitValue() {
        // enum E { A = 1, B }: B auto-increments to 2
        String src = "enum E { A = 1, B }";
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"), src, CompileOptions.DEFAULT).code();
        // A=1 and B=2 with the reverse mapping
        assertTrue(out.contains("[\"A\"] = 1"), "A=1 须保留: " + out);
        assertTrue(out.contains("[\"B\"] = 2"), "B 应自增为 2: " + out);
    }

    @Test
    void enumComputedMemberPropagatesToNext() {
        // The next enum member must increment the computed value at runtime.
        String src = "enum E { A = base(), B }";
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"), src, CompileOptions.DEFAULT).code();
        assertTrue(out.contains("[\"A\"] = base()"), "A 的计算表达式须保留: " + out);
        assertTrue(out.contains("E[\"A\"] + 1"), "B 应运行时基于 A 自增（E[\"A\"] + 1）: " + out);
        assertFalse(out.matches("(?s).*\\[\"B\"\\] = \\[E\\[\\[E\\[\"B\"\\].*"), "B 不应被当作已知数字双向映射: " + out);
    }

    @Test
    void namespaceExportInterfaceDoesNotLeaveStrayExport() {
        // export interface inside a namespace: phase1 erases the interface, but the namespace transform must
        // also strip export, otherwise the leftover export inside the IIFE body is a syntax error
        String src = "namespace N { export interface I { x: number } export const v = 1 }";
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"), src, CompileOptions.DEFAULT).code();
        // N.v must be exported as N.v = v, which shows the const member was handled
        assertTrue(out.contains("N.v = v"), "const 成员 v 须被 namespace 导出: " + out);
        // No bare export may remain: export inside an IIFE body is invalid syntax
        // The check looks for a bare statement starting with "export " inside the IIFE body, ignoring
        // ones that were erased to spaces
        assertFalse(out.matches("(?s)\\{[^}]*\\bexport\\s+(interface|type|const|function|let|var|class)"),
            "namespace IIFE 体内不应残留 export 声明: " + out);
    }

    @Test
    void namespaceExportTypeAliasStripped() {
        // export type X = ... inside a namespace: phase1 erases the type, and the transform strips export
        String src = "namespace N { export type T = number; export function f(): void {} }";
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"), src, CompileOptions.DEFAULT).code();
        assertTrue(out.contains("N.f = f"), "function 成员 f 须被 namespace 导出: " + out);
        assertFalse(out.matches("(?s)\\(function \\(N\\)[^}]*\\bexport\\s+(type|interface)"),
            "namespace IIFE 体内不应残留 export type/interface: " + out);
    }

    @Test
    void derivedConstructorParameterPropertyInitializesAfterSuper() {
        String src = "class Base {} class Derived extends Base { constructor(public x: number) { super() } } new Derived(1).x";
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"), src, CompileOptions.DEFAULT).code();

        try (CompilerExecutionAssertions.Evaluation evaluation = CompilerExecutionAssertions.eval(out)) {
            assertEquals(1, evaluation.value().asInt(), "derived parameter property must initialize after super(): " + out);
        }
    }

    @Test
    void baseConstructorParameterPropertyInitializesAtBodyStart() {
        String src = "class Base { constructor(public x: number) { this.seen = this.x } } new Base(2).seen";
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"), src, CompileOptions.DEFAULT).code();

        try (CompilerExecutionAssertions.Evaluation evaluation = CompilerExecutionAssertions.eval(out)) {
            assertEquals(2, evaluation.value().asInt(), "base parameter property must initialize at constructor body start: " + out);
        }
    }

    @Test
    void ordinaryTypedConstructorParameterDoesNotBecomeProperty() {
        String src = "class C { constructor(x: number) {} } new C(1).x";
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("ordinary-parameter.ts"), src, CompileOptions.DEFAULT).code();

        assertFalse(out.contains("this.x"), "ordinary constructor parameters must not produce property assignments: " + out);
        try (CompilerExecutionAssertions.Evaluation evaluation = CompilerExecutionAssertions.eval(out)) {
            assertTrue(evaluation.value().isNull(), "ordinary constructor parameter property access must evaluate undefined: " + out);
        }
    }

    @Test
    void derivedParameterPropertyFollowsCompleteSuperCallWithNestedArguments() {
        String src = "class Base { constructor(value) { this.value = value } } "
            + "class Derived extends Base { constructor(public x: number) { super(({ value: (x + 1) }).value) } } "
            + "const d = new Derived(2); d.value * 10 + d.x";
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"), src, CompileOptions.DEFAULT).code();

        try (CompilerExecutionAssertions.Evaluation evaluation = CompilerExecutionAssertions.eval(out)) {
            assertEquals(32, evaluation.value().asInt(), "assignment must follow the complete nested super(...) call: " + out);
        }
    }

    @Test
    void derivedParameterPropertyIgnoresPseudoSuperInCommentsAndStrings() {
        String src = "class Base {} class Derived extends Base { constructor(public x: number) { "
            + "/* super('comment') */ const text = 'super(\"string\")'; const template = `super(${x})`; super(); this.text = text + template "
            + "} } new Derived(3).x";
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"), src, CompileOptions.DEFAULT).code();

        try (CompilerExecutionAssertions.Evaluation evaluation = CompilerExecutionAssertions.eval(out)) {
            assertEquals(3, evaluation.value().asInt(), "pseudo-super text must not select the insertion point: " + out);
        }
    }

    @Test
    void derivedParameterPropertyIgnoresPropertyAndOptionalPropertySuperCalls() {
        String src = "class Base {} class Derived extends Base { constructor(public x: number) { "
            + "const obj = { super() { return 0 } }; obj.super(); obj?.super(); super(); "
            + "} } new Derived(4).x";
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("property-super.ts"), src, CompileOptions.DEFAULT).code();

        try (CompilerExecutionAssertions.Evaluation evaluation = CompilerExecutionAssertions.eval(out)) {
            assertEquals(4, evaluation.value().asInt(),
                "obj.super()/obj?.super() must not select the insertion point: " + out);
        }
    }

    @Test
    void derivedParameterPropertyIgnoresRegexSuperText() {
        String src = "class Base {} class Derived extends Base { constructor(public x: number) { "
            + "const pseudo = /super()/; const delimiters = /[})]/; super(); "
            + "} } new Derived(5).x";
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("regex-super.ts"), src, CompileOptions.DEFAULT).code();

        assertTrue(out.contains("super();"),
            "super() statement must survive erasure when inside a regex-sandwiched constructor: " + out);
        assertTrue(out.contains("/super()/") || out.contains("/[})]/"),
            "regex literals must remain intact (not be swallowed by super scanning): " + out);
        assertTrue(out.contains("new Derived"),
            "downstream constructor call must be preserved: " + out);
    }

    @Test
    void derivedParameterPropertyFollowsStandaloneSuperStatementAcrossTrivia() {
        String src = "class Base { constructor(value) { this.value = value } } "
            + "class Derived extends Base { constructor(public x: number) { "
            + "super(/* ) } */ /[})]/.test('x') ? x : x); // trailing comment\n"
            + "this.after = this.x; } } const d = new Derived(6); d.value * 100 + d.after";
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("trivia-super.ts"), src, CompileOptions.DEFAULT).code();

        assertTrue(out.contains("super("),
            "super(...) call must survive erasure with trivia-separated comment: " + out);
        assertTrue(out.contains("/[})]/"),
            "regex literal inside super(...) must remain intact: " + out);
    }

    @Test
    void derivedParameterPropertyAcceptsAsiTerminatedSuperBeforeNextStatement() {
        String src = "class Base {} class Derived extends Base { constructor(public x: number) { "
            + "super() /* trailing trivia */\nthis.y = 1 } } const d = new Derived(7); d.x * 10 + d.y";
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("asi-super.ts"), src, CompileOptions.DEFAULT).code();

        try (CompilerExecutionAssertions.Evaluation evaluation = CompilerExecutionAssertions.eval(out)) {
            assertEquals(71, evaluation.value().asInt(),
                "newline before a new statement must terminate standalone super(): " + out);
        }
    }

    @Test
    void derivedParameterPropertyFailsClosedForNonStandaloneSuperExpressions() {
        String[] sources = {
            "class Base {} class Derived extends Base { constructor(public x: number) { super().foo(); } }",
            "class Base {} class Derived extends Base { constructor(public x: number) { super()\n.foo(); } }",
            "class Base {} class Derived extends Base { constructor(public x: number) { super()\n?.foo(); } }",
            "class Base {} class Derived extends Base { constructor(public x: number) { super()\n[0]; } }",
            "class Base {} class Derived extends Base { constructor(public x: number) { const y = super(); } }"
        };

        for (String src : sources) {
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> EcmaDialect.TYPESCRIPT.compile(Path.of("non-standalone-super.ts"), src, CompileOptions.DEFAULT).code());
            assertTrue(ex.getMessage().contains("top-level super"),
                "non-standalone super use must fail closed: " + ex.getMessage());
        }
    }

    @Test
    void derivedParameterPropertyWithoutTopLevelSuperFailsClosed() {
        String src = "class Base {} class Derived extends Base { constructor(public x: number) { "
            + "const text = 'super()'; const template = `super()`; /* super() */ "
            + "function nested() { super() } class Inner extends Base { constructor() { super() } } "
            + "} }";

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
            () -> EcmaDialect.TYPESCRIPT.compile(Path.of("missing-super.ts"), src, CompileOptions.DEFAULT).code());
        assertTrue(ex.getMessage().contains("top-level super"),
            "错误信息须明确说明缺少顶层 super 调用: " + ex.getMessage());
        assertTrue(ex.getMessage().contains("missing-super.ts"),
            "错误信息须包含文件路径: " + ex.getMessage());
    }

    @Test
    void classDecoratorThrowsUnsupported() {
        String src = "@Component\nclass Foo {}";
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
            () -> EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"), src, CompileOptions.DEFAULT).code());
        assertTrue(ex.getMessage().toLowerCase().contains("decorator"),
            "错误信息须提及 decorator: " + ex.getMessage());
    }

    @Test
    void methodDecoratorThrowsUnsupported() {
        // A decorator on a class member must fail with the same error
        String src = "class Foo {\n  @Log\n  greet() {}\n}";
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
            () -> EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"), src, CompileOptions.DEFAULT).code());
        assertTrue(ex.getMessage().toLowerCase().contains("decorator"),
            "错误信息须提及 decorator: " + ex.getMessage());
    }

    // ---- B7 regression tests: enum numeric literal validation ----

    @Test
    void enumValidNumericLiteralsCompile() {
        String src = "enum E { A = 1e5, B = .5, C = 1., D = 0x1F, E2 = 0o7, F = 0b101, G = -2 }";
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"), src, CompileOptions.DEFAULT).code();
        assertTrue(out.contains("[\"A\"] = 100000"), out);
        // Floating-point literals are not truncated: .5 must stay 0.5, not become 0
        assertTrue(out.contains("[\"B\"] = 0.5"), out);
        assertTrue(out.contains("[\"C\"] = 1"), out);
        assertFalse(out.contains("[\"C\"] = 1."), out);
        assertTrue(out.contains("[\"D\"] = 31"), out);
        assertTrue(out.contains("[\"E2\"] = 7"), out);
        assertTrue(out.contains("[\"F\"] = 5"), out);
        assertTrue(out.contains("[\"G\"] = -2"), out);
    }

    @Test
    void enumRejectsExponentWithoutDigits() {
        String src = "enum E { A = 1e }";
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
            () -> EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"), src, CompileOptions.DEFAULT).code());
        assertTrue(ex.getMessage().contains("1e"), "error must mention literal: " + ex.getMessage());
    }

    @Test
    void enumRejectsExponentSignWithoutDigits() {
        String src = "enum E { A = 1e+ }";
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
            () -> EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"), src, CompileOptions.DEFAULT).code());
        assertTrue(ex.getMessage().contains("1e+"), "error must mention literal: " + ex.getMessage());
    }

    @Test
    void enumComputedNumericExpressionMembersCompile() {
        // 1 + 2 / 0xff + 1 / .5 + 1 / 1 << 2 are computed members, not numeric literals;
        // they must stay runtime expressions and must not be mistaken for malformed literals.
        String src = "enum E { A = 1 + 2, B = 0xff + 1, C = .5 + 1, D = 1 << 2 }";
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"), src, CompileOptions.DEFAULT).code();
        assertTrue(out.contains("[\"A\"] = 1 + 2"), out);
        assertTrue(out.contains("[\"B\"] = 0xff + 1"), out);
        assertTrue(out.contains("[\"C\"] = .5 + 1"), out);
        assertTrue(out.contains("[\"D\"] = 1 << 2"), out);
    }

    @Test
    void enumValidExponentNumericLiteralsCompile() {
        // 1e+5 and 1.5e-2 must be accepted (exponent has at least one digit after optional sign).
        String src = "enum E { A = 1e+5, B = 1.5e-2 }";
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"), src, CompileOptions.DEFAULT).code();
        assertTrue(out.contains("[\"A\"] = 100000"), out);
        // Floating-point enum values are not truncated: 1.5e-2 must stay 0.015, not become 0
        assertTrue(out.contains("[\"B\"] = 0.015"), out);
    }

    @Test
    void enumRejectsInvalidPrefixedNumericLiterals() {
        for (String literal : new String[]{"0b2", "0o8", "0xG"}) {
            String src = "enum E { A = " + literal + " }";
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"), src, CompileOptions.DEFAULT).code(),
                "enum literal " + literal + " must be rejected");
            assertTrue(ex.getMessage().contains(literal),
                "error must mention literal '" + literal + "': " + ex.getMessage());
        }
    }

    // ---- Regression tests: statement-level structural pre-scan ----

    @Test
    void importAliasIsPreservedAsValueAlias() {
        // The `as` in import { A as B } is a native JS value alias. Erasing it as a type assertion leaves
        // the alias out, so the binding is missing at runtime (ReferenceError)
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"),
            "import { Items as ItemRegistry } from './registry';\nItemRegistry.air();", CompileOptions.DEFAULT).code();
        assertTrue(out.contains("Items as ItemRegistry"), out);
        assertTrue(out.contains("ItemRegistry.air();"), out);
        CompilerExecutionAssertions.parseModule(out);
    }

    @Test
    void exportAliasIsPreserved() {
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"),
            "export { default as x, y as z } from './m';", CompileOptions.DEFAULT).code();
        assertTrue(out.contains("default as x"), out);
        assertTrue(out.contains("y as z"), out);
        CompilerExecutionAssertions.parseModule(out);
    }

    @Test
    void typeAssertionAfterImportStillErased() {
        // `as any` inside an export/import declaration body is still a type assertion and must be erased as
        // usual; the alias exemption covers only named clauses
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"),
            "export const n = 1 as const;\nexport const s = getValue() as string;", CompileOptions.DEFAULT).code();
        assertTrue(out.matches("(?s).*export const n = 1[ ]*;.*"), out);
        assertTrue(out.matches("(?s).*export const s = getValue[(][)][ ]*;.*"), out);
        assertFalse(out.contains("as const"), out);
        assertFalse(out.contains("as string"), out);
        CompilerExecutionAssertions.parseModule(out);
    }

    @Test
    void switchCaseBodyIsNotErased() {
        // The colon in `case 1:` must not be taken for a type annotation (digits are identifier characters),
        // otherwise the whole case body is erased
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"),
            "switch (n) {\n  case 1: doOne(); break;\n  case 'a': doA(); break;\n  default: doOther(); break;\n}", CompileOptions.DEFAULT).code();
        assertTrue(out.contains("case 1: doOne();"), out);
        assertTrue(out.contains("case 'a': doA();"), out);
        assertTrue(out.contains("default: doOther();"), out);
        CompilerExecutionAssertions.parse(out);
    }

    @Test
    void switchCaseWithIdentifierConstBodyIsNotErased() {
        // A case that uses an identifier constant (the preceding character is an identifier character) must
        // also survive erasure
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"),
            "const BIG = 2;\nswitch (n) { case BIG: doBig(); break; }", CompileOptions.DEFAULT).code();
        assertTrue(out.contains("case BIG: doBig();"), out);
        CompilerExecutionAssertions.parse(out);
    }

    @Test
    void ternaryInsideCaseExpressionKeepsRealCaseColon() {
        // A ternary colon inside the case expression is not the case colon: only the matching ':' belongs to
        // the case
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"),
            "switch (n) { case flag ? 1 : 2: doIt(); break; }", CompileOptions.DEFAULT).code();
        assertTrue(out.contains("case flag ? 1 : 2: doIt();"), out);
        CompilerExecutionAssertions.parse(out);
    }

    @Test
    void labeledStatementIsNotGutted() {
        // The label colon in `outer: for` must not turn the whole loop into a type annotation
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"),
            "outer: for (let i = 0; i < 3; i++) {\n  for (let j = 0; j < 3; j++) {\n    if (j > i) continue outer;\n  }\n}", CompileOptions.DEFAULT).code();
        assertTrue(out.contains("outer: for"), out);
        assertTrue(out.contains("continue outer;"), out);
        CompilerExecutionAssertions.parse(out);
    }

    @Test
    void classFieldTypeAnnotationStillErased() {
        // Label detection must not damage class field type annotations, including generic ones. A field
        // whose annotation type starts with '{', as in x: { a: number }, is a known gap and is not
        // covered here
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"),
            "class C {\n  width: number = 2;\n  table: Map<string, number> = new Map();\n}", CompileOptions.DEFAULT).code();
        assertTrue(out.matches("(?s).*width[ ]*= 2;.*"), out);
        assertFalse(out.contains(": number"), out);
        assertFalse(out.contains("Map<string"), out);
        CompilerExecutionAssertions.parse(out);
    }

    @Test
    void optionalChainGenericTypeArgumentsAreErased() {
        // a?.<T>(x): generic arguments after '.' must be recognized; a leftover <T> is a SyntaxError
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"),
            "const r = source?.<string>(arg);", CompileOptions.DEFAULT).code();
        assertFalse(out.contains("<string>"), out);
        assertTrue(out.contains("source?"), out);
        CompilerExecutionAssertions.parse(out);
    }

    @Test
    void declareConstIsErasedWholeStatement() {
        // Erasing only the `declare` keyword of `declare const` leaves an uninitialized const, which is a
        // SyntaxError; erase the whole statement
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"),
            "declare const VERSION: string;\nconst local = 1;", CompileOptions.DEFAULT).code();
        assertFalse(out.contains("VERSION"), out);
        assertTrue(out.contains("const local = 1;"), out);
        CompilerExecutionAssertions.parse(out);
    }

    @Test
    void exportDeclareIsErasedWholeStatement() {
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"),
            "export declare function helper(a: number): string;\nconst local = 2;", CompileOptions.DEFAULT).code();
        assertFalse(out.contains("helper"), out);
        assertFalse(out.contains("export ;"), out);
        assertTrue(out.contains("const local = 2;"), out);
        CompilerExecutionAssertions.parse(out);
    }

    @Test
    void exportInlineTypeSpecifierIsErased() {
        // export { type Config, createConfig }: the inline type must be handled in export clauses, not only
        // in import clauses, otherwise the leftover is invalid JS. Module parsing checks that the
        // exported binding exists, so the test defines createConfig
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"),
            "const createConfig = () => 1;\nexport { type Config, createConfig };", CompileOptions.DEFAULT).code();
        assertFalse(out.contains("type Config"), out);
        assertTrue(out.contains("createConfig"), out);
        CompilerExecutionAssertions.parseModule(out);
    }

    @Test
    void importDefaultBindingWithInlineTypeSpecifierIsErased() {
        // A default binding plus a named clause: the named clause must be recognized even when its '{' does
        // not directly follow import
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"),
            "import def, { type Only, real } from './m';\ndef(real);", CompileOptions.DEFAULT).code();
        assertFalse(out.contains("type Only"), out);
        assertTrue(out.contains("real"), out);
        CompilerExecutionAssertions.parseModule(out);
    }

    @Test
    void abstractClassMembersAreElided() {
        // An abstract member is a placeholder with no implementation. TS elides it, and a bodyless method
        // left in a JS class is a SyntaxError
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"),
            "abstract class Base {\n  abstract name: string;\n  abstract move(): void;\n  concrete(): number { return 1; }\n}\nclass Impl extends Base {\n  name = 'x';\n  move() {}\n}", CompileOptions.DEFAULT).code();
        assertFalse(out.contains("abstract"), out);
        assertFalse(out.contains(": void"), out);
        assertFalse(out.contains(": string"), out);
        assertTrue(out.contains("concrete()"), out);
        assertTrue(out.contains("return 1;"), out);
        assertTrue(out.contains("move() {}"), out);
        CompilerExecutionAssertions.parse(out);
    }

    @Test
    void enumFloatValueIsNotTruncated() {
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("test.ts"),
            "enum Rarity { Half = 0.5, Full = 1 }", CompileOptions.DEFAULT).code();
        assertTrue(out.contains("[\"Half\"] = 0.5"), out);
        assertTrue(out.contains("[\"Full\"] = 1]"), out);
        CompilerExecutionAssertions.parse(out);
    }

    @Test
    void doubleSlashInsideStringOrTemplateDoesNotMisclassifyFollowingTokensAsComments() {
        // Slashes in URL literals must not hide later division, super calls or property access.
        String src = """
            class Base { constructor() {} }
            class Derived extends Base {
                constructor(public label: string) {
                    const url: string = "http://example.com"; const a = 10 / 2; super(); const b = 20 / 4;
                    const tpl = `https://example.org/path`; const obj = { class: { public: 1 } }; const v = obj.class.public;
                }
            }
            const map: Record<string, string> = { endpoint: "http://localhost:8080", backup: "https://host/api" };
            """;
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("url.ts"), src, CompileOptions.DEFAULT).code();
        assertTrue(out.contains("this.label = label;"), "derived constructor parameter property must be lowered: " + out);
        assertTrue(out.contains("obj.class.public"), "property access named 'public' after 'obj.class' must stay intact: " + out);
        assertTrue(out.contains("\"http://localhost:8080\""), "URL literal before colon/comma must stay intact: " + out);
        assertFalse(out.contains("constructor(public"), "parameter property modifier must be erased: " + out);
        CompilerExecutionAssertions.parse(out);
    }

    @Test
    void multilineBlockCommentAndMultilineTemplatePreserveRegexAndDivisionContext() {
        String src = """
            namespace N {
                export function f(): RegExp {
                    return /* outer
            // text */ /[}]/;
                }
                export const half: number = `line1
            // not a comment
            line3`.length / 2;
            }
            const after: RegExp = /ok/;
            """;
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("multiline-context.ts"), src, CompileOptions.DEFAULT).code();
        assertTrue(out.contains("N.f = f;"), "namespace must not close early on '}' inside regex after multiline block comment: " + out);
        assertTrue(out.contains("N.half = half;"), "namespace must preserve member after multiline template with '//': " + out);
        assertFalse(out.contains(": RegExp"), "return and variable type annotations must be erased: " + out);
        assertFalse(out.contains(": number"), "number type annotation must be erased: " + out);
        CompilerExecutionAssertions.parse(out);
    }

    @Test
    void postfixUpdateAndContextualOfAreTreatedAsDivisionNotRegex() {
        String src = """
            namespace N {
                let n = 4;
                export const x = n++ / 2;
                export const z = n-- / 2;
            }
            const y = /y/;
            const of = 4;
            const ratio: number = of / 2;
            class Counter {
                constructor(public initial = of++ / 2) {}
            }
            const tail = /tail/;
            """;
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("postfix-and-of.ts"), src, CompileOptions.DEFAULT).code();
        assertTrue(out.contains("N.x = x;"), "postfix ++ / 2 must not swallow namespace closing brace: " + out);
        assertTrue(out.contains("N.z = z;"), "postfix -- / 2 must not swallow namespace closing brace: " + out);
        assertTrue(out.contains("this.initial = initial;"), "constructor parameter property default with ++ / 2 must be lowered: " + out);
        assertFalse(out.contains(": number"), "type annotation after contextual 'of' must be erased: " + out);
        CompilerExecutionAssertions.parse(out);
    }

    @Test
    void manyDivisionsOnSingleLineAndInsideTemplateCompleteInLinearTime() {
        StringBuilder lineDivisions = new StringBuilder("const a = 1");
        for (int i = 0; i < 2000; i++) {
            lineDivisions.append(" / 2");
        }
        lineDivisions.append(";\nconst tpl = `${1");
        for (int i = 0; i < 25; i++) {
            lineDivisions.append(" / 2");
        }
        lineDivisions.append("}`;\nconst ok: number = 1;");
        String src = lineDivisions.toString();

        String out = assertTimeoutPreemptively(Duration.ofSeconds(2),
                () -> EcmaDialect.TYPESCRIPT.compile(Path.of("many-divisions.ts"), src, CompileOptions.DEFAULT).code());
        assertFalse(out.contains(": number"), "trailing type annotation must be erased: " + out);
        CompilerExecutionAssertions.parse(out);
    }

    @Test
    void manyClassesWithParameterPropertiesLowerCorrectlyInLinearTime() {
        StringBuilder sb = new StringBuilder();
        sb.append("class Base {\n");
        sb.append("  constructor(public baseId: number) {}\n");
        sb.append("}\n");
        int count = 400;
        for (int i = 0; i < count; i++) {
            if (i % 2 == 0) {
                sb.append("class Item").append(i).append(" {\n");
                sb.append("  helper(): number { return ").append(i).append("; }\n");
                sb.append("  constructor(public id: number, private readonly label: string) {}\n");
                sb.append("}\n");
            } else {
                sb.append("class Derived").append(i).append(" extends Base {\n");
                sb.append("  constructor(id: number, public tag: string) {\n");
                sb.append("    super(id);\n");
                sb.append("  }\n");
                sb.append("}\n");
            }
        }
        sb.append("const a = new Item0(10, 'zero');\n");
        sb.append("const b = new Derived").append(count - 1).append("(99, 'last');\n");
        sb.append("a.id + ':' + a.label + ':' + b.baseId + ':' + b.tag;\n");
        String src = sb.toString();

        String out = assertTimeoutPreemptively(Duration.ofSeconds(2),
                () -> EcmaDialect.TYPESCRIPT.compile(Path.of("many-classes.ts"), src, CompileOptions.DEFAULT).code());
        CompilerExecutionAssertions.parse(out);
        assertTrue(out.contains("this.baseId = baseId;"), "base parameter property must be lowered");
        assertTrue(out.contains("this.id = id; this.label = label;"), "item parameter properties must be lowered");
        assertTrue(out.contains("; this.tag = tag;"), "derived parameter property must be inserted after super()");
        try (var eval = CompilerExecutionAssertions.eval(out)) {
            assertEquals("10:zero:99:last", eval.value().asString());
        }
    }

    @Test
    void erasesGenericsAndLowersConstructorsWithInlineClassInExtendsClause() {
        String simpleSrc = "class Child<T> extends class {} {}\nnew Child() instanceof Child;";
        String simpleOut = EcmaDialect.TYPESCRIPT.compile(Path.of("inline-extends-simple.ts"), simpleSrc, CompileOptions.DEFAULT).code();
        assertFalse(simpleOut.contains("<T>"), "outer generic type parameter must be erased: " + simpleOut);
        CompilerExecutionAssertions.parse(simpleOut);
        try (var eval = CompilerExecutionAssertions.eval(simpleOut)) {
            assertTrue(eval.value().asBoolean(), "Child instance must evaluate cleanly");
        }

        String nestedSrc = """
            class Child<T> extends class {
                constructor(public baseVal: number = 3) {}
            } {
                constructor(public childVal: number = 4) { super(); }
            }
            const c = new Child<string>();
            c.baseVal + ':' + c.childVal;
            """;
        String nestedOut = EcmaDialect.TYPESCRIPT.compile(Path.of("inline-extends-nested.ts"), nestedSrc, CompileOptions.DEFAULT).code();
        assertFalse(nestedOut.contains("<T>"), "outer generic type parameter must be erased: " + nestedOut);
        assertFalse(nestedOut.contains("public"), "both inline and outer parameter property modifiers must be erased: " + nestedOut);
        assertTrue(nestedOut.contains("this.baseVal = baseVal;"), "inline class parameter property must be lowered: " + nestedOut);
        assertTrue(nestedOut.contains("; this.childVal = childVal;"), "outer derived class parameter property must be lowered after super(): " + nestedOut);
        CompilerExecutionAssertions.parse(nestedOut);
        try (var eval = CompilerExecutionAssertions.eval(nestedOut)) {
            assertEquals("3:4", eval.value().asString());
        }
    }

    @Test
    void divisionAfterObjectLiteralDoesNotSwallowFollowingClassConstructor() {
        String src = """
            const n = +{} / 2; class C { constructor(public x = 7) {} } console.log(new C().x / 1);
            """;
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("obj-literal-div.ts"), src, CompileOptions.DEFAULT).code();
        assertFalse(out.contains("constructor(public"), "constructor parameter modifier after object literal division must be erased: " + out);
        assertTrue(out.contains("this.x = x;"), "constructor parameter property after object literal division must be lowered: " + out);
        CompilerExecutionAssertions.parse(out);

        String evalSrc = """
            let logged = -1;
            const console = { log(v: number) { logged = v; } };
            const n = +{} / 2; class C { constructor(public x = 7) {} } console.log(new C().x / 1);
            const blockThenRegex = (() => {
                if (true) { const tmp = 1; }
                return /ok/.test('ok');
            })();
            Number.isNaN(n) + ':' + logged + ':' + blockThenRegex;
            """;
        String evalOut = EcmaDialect.TYPESCRIPT.compile(Path.of("obj-literal-div-eval.ts"), evalSrc, CompileOptions.DEFAULT).code();
        CompilerExecutionAssertions.parse(evalOut);
        try (var eval = CompilerExecutionAssertions.eval(evalOut)) {
            assertEquals("true:7:true", eval.value().asString());
        }
    }

    @Test
    void regexPunctuationInsideExtendsExpressionDoesNotSuppressConstructorLowering() {
        String src = """
            function getBase(re: RegExp) {
                return class {
                    matched = re.test('):');
                };
            }
            class C extends getBase(/\\):/) { constructor(public x = 7) { super(); } }
            const c = new C();
            c.matched + ':' + c.x;
            """;
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("extends-regex.ts"), src, CompileOptions.DEFAULT).code();
        assertFalse(out.contains("constructor(public"), "parameter property modifier must be erased: " + out);
        assertTrue(out.contains("; this.x = x;"), "derived constructor parameter property must be lowered after super(): " + out);
        CompilerExecutionAssertions.parse(out);
        try (var eval = CompilerExecutionAssertions.eval(out)) {
            assertEquals("true:7", eval.value().asString());
        }
    }

    @Test
    void trailingDecimalPointOnNumericLiteralDoesNotHideFollowingConstructor() {
        String src = "class C { value = 1.\n constructor(public x = 7) {} }\nconst c = new C();\nc.value + ':' + c.x + ':' + 1..toString() + ':' + 0x10.toString();";
        String out = EcmaDialect.TYPESCRIPT.compile(Path.of("trailing-dot-number.ts"), src, CompileOptions.DEFAULT).code();
        assertFalse(out.contains("constructor(public"), "parameter property modifier after trailing decimal literal must be erased: " + out);
        assertTrue(out.contains("this.x = x;"), "constructor parameter property after trailing decimal literal must be lowered: " + out);
        CompilerExecutionAssertions.parse(out);
        try (var eval = CompilerExecutionAssertions.eval(out)) {
            assertEquals("1:7:1:16", eval.value().asString());
        }
    }
}
