package com.tkisor.nekojs.core.compiler;

import com.tkisor.nekojs.core.compiler.python.PythonTranspilerPlugin;
import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.api.compiler.NekoCompileException;
import com.tkisor.nekojs.core.compiler.python.PythonToJsCompiler;
import com.tkisor.nekojs.core.error.SourceMapRegistry;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Duration;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/// Checks [PythonToJsCompiler] output and runs emitted scripts in GraalJS
/// with [CompilerExecutionAssertions].
class PythonToJsCompilerTest {


    private String py(String src) throws Exception {
        return PythonToJsCompiler.compile(Path.of("test.py"), src, CompileOptions.DEFAULT).code();
    }

    /// Removes the trailing module export for script-mode evaluation, where ESM syntax is invalid.
    /// @see CompilerExecutionAssertions#evalAutomatic
    private static String asScript(String js) {
        return js.replaceFirst("\\nexport \\{[^}]*\\};\\s*$", "");
    }

    private long evalInt(String src) throws Exception {
        try (var eval = CompilerExecutionAssertions.eval(asScript(py(src)))) {
            return eval.value().asLong();
        }
    }

    private String evalString(String src) throws Exception {
        try (var eval = CompilerExecutionAssertions.eval(asScript(py(src)))) {
            return eval.value().asString();
        }
    }

    private boolean evalBool(String src) throws Exception {
        try (var eval = CompilerExecutionAssertions.eval(asScript(py(src)))) {
            return eval.value().asBoolean();
        }
    }

    private double evalDouble(String src) throws Exception {
        try (var eval = CompilerExecutionAssertions.eval(asScript(py(src)))) {
            return eval.value().asDouble();
        }
    }

    @Test
    void pythonPluginDeclaresOnlyItsOwnExtension() {
        var registry = ScriptCompilerRegistry.createRuntimeRegistry();
        new PythonTranspilerPlugin().registerScriptCompilers(registry);
        assertEquals("nekojs:python", registry.capture(".py").frontend().id());
        assertEquals(registry.capture("py"), registry.capture(".PY"));
        assertNull(registry.capture(".ts").compiler());
        assertThrows(IllegalArgumentException.class, () -> registry.capture(null));
    }

    @Test
    void functionAndReturn() throws Exception {
        String js = py("def f(x):\n    return x * 2\nf(21)");
        assertTrue(js.contains("function f(x)"), js);
        assertTrue(js.contains("return"), js);
        assertEquals(42, evalInt("def f(x):\n    return x * 2\nf(21)"));
    }

    @Test
    void arithmeticPrecedence() throws Exception {
        assertEquals(14, evalInt("2 + 3 * 4"));
        assertEquals(-6, evalInt("2 - 2 * 4"));
        assertEquals(16, evalInt("2 ** 4"));
    }

    @Test
    void ifElifElse() throws Exception {
        String src = """
                def grade(s):
                    if s >= 90:
                        return 'A'
                    elif s >= 80:
                        return 'B'
                    else:
                        return 'C'
                grade(85)
                """;
        String js = py(src);
        assertTrue(js.contains("else if"), "elif must lower to else if: " + js);
        assertEquals("B", evalString(src));
        assertEquals("A", evalString(src.replace("grade(85)", "grade(95)")));
        assertEquals("C", evalString(src.replace("grade(85)", "grade(50)")));
    }

    @Test
    void forRangeSum() throws Exception {
        String src = """
                total = 0
                for i in range(5):
                    total += i
                total
                """;
        String js = py(src);
        assertTrue(js.contains("for (var i of"), js);
        assertTrue(js.contains("__nekoRange(5)"), js);
        assertFalse(js.contains("Array.from({length}"), js);
        assertEquals(10, evalInt(src));
    }

    @Test
    void whileLoop() throws Exception {
        String src = """
                n = 1
                while n < 16:
                    n *= 2
                n
                """;
        assertEquals(16, evalInt(src));
    }

    @Test
    void fStringInterpolation() throws Exception {
        String src = """
                name = 'neko'
                f"hi {name}!"
                """;
        String js = py(src);
        assertTrue(js.contains("`hi ${__nekoPyStr(name)}!`"), "f-string must apply Python text conversion: " + js);
        assertEquals("hi neko!", evalString(src));
    }

    @Test
    void listComprehension() throws Exception {
        String src = "[x * x for x in range(4)][2]";
        String js = py(src);
        assertTrue(js.contains("for (var x of ") && js.contains("yield "), js);
        assertEquals(4, evalInt(src));
    }

    @Test
    void listComprehensionWithFilter() throws Exception {
        String src = "[x for x in range(10) if x > 5][1]";
        String js = py(src);
        assertTrue(js.contains("if (__nekoTruthy("), js);
        assertEquals(7, evalInt(src));
    }

    @Test
    void tupleUnpacking() throws Exception {
        String src = """
                a, b = 1, 2
                a + b
                """;
        String js = py(src);
        assertTrue(js.contains("var [a, b] ="), js);
        assertEquals(3, evalInt(src));
    }

    @Test
    void recursion() throws Exception {
        String src = """
                def fact(n):
                    if n <= 1:
                        return 1
                    return n * fact(n - 1)
                fact(5)
                """;
        assertEquals(120, evalInt(src));
    }

    @Test
    void nestedFunctionClosure() throws Exception {
        String src = """
                def adder(n):
                    def add(x):
                        return x + n
                    return add(10)
                adder(5)
                """;
        assertEquals(15, evalInt(src));
    }

    @Test
    void classWithInitAndMethod() throws Exception {
        String src = """
                class Counter:
                    def __init__(self, start=0):
                        self.count = start
                    def bump(self):
                        self.count += 1
                        return self.count
                c = Counter(10)
                c.bump()
                """;
        String js = py(src);
        assertTrue(js.contains("class Counter"), js);
        assertTrue(js.contains("constructor(start = 0)"), "__init__→constructor, self dropped: " + js);
        assertTrue(js.contains("this.count"), "self→this: " + js);
        assertEquals(11, evalInt(src));
    }

    @Test
    void classInheritanceAndSuper() throws Exception {
        String src = """
                class Animal:
                    def __init__(self, name):
                        self.name = name
                class Dog(Animal):
                    def __init__(self, name, trick):
                        super().__init__(name)
                        self.trick = trick
                    def describe(self):
                        return self.name + self.trick
                Dog('rex', 'sit').describe()
                """;
        String js = py(src);
        assertTrue(js.contains("class Dog extends Animal"), js);
        assertTrue(js.contains("super(name)"), "super().__init__→super(): " + js);
        assertEquals("rexsit", evalString(src));
    }

    @Test
    void classStaticMethod() throws Exception {
        String src = """
                class Math2:
                    @staticmethod
                    def double(x):
                        return x * 2
                Math2.double(21)
                """;
        String js = py(src);
        assertTrue(js.contains("static double(x)"), "@staticmethod→static method: " + js);
        assertEquals(42, evalInt(src));
    }

    @Test
    void classBodyAssignBecomesInstanceField() throws Exception {
        // The compiler emits an instance field so Python's self.x is readable as this.x.
        String js = py("class C:\n    x = 5");
        assertTrue(js.contains(" x = 5;"), "class-body assign → instance field: " + js);
        assertFalse(js.contains("static x"), "class attribute must not be static: " + js);
        assertEquals(5, evalInt("class C:\n    x = 5\nC().x"));
    }

    @Test
    void classDocstringIsDroppedToComment() throws Exception {
        // The compiler emits a comment because JS class bodies cannot contain bare string statements.
        String js = py("class C:\n    'doc'\n    x = 1");
        assertTrue(js.contains("// docstring: doc"), "docstring → comment: " + js);
        assertFalse(js.contains("\"doc\";"), "docstring must not become an expression statement: " + js);
        assertEquals(1, evalInt("class C:\n    'doc'\n    x = 1\nC().x"));
    }

    @Test
    void builtins() throws Exception {
        assertEquals(7, evalInt("abs(-7)"));
        assertEquals(1, evalInt("min([3, 1, 2])"));
        assertEquals(9, evalInt("max(1, 9, 5)"));
        assertEquals(10, evalInt("sum([1, 2, 3, 4])"));
        assertEquals(42, evalInt("int('42')"));
        assertEquals("7", evalString("str(7)"));
        assertEquals(5, evalInt("len('hello')"));
        assertFalse(evalBool("bool(0)"));
        assertTrue(evalBool("bool(1)"));
        assertEquals(1, evalInt("sorted([3, 1, 2])[0]"));
    }

    @Test
    void importEmitsEsmModuleSyntax() throws Exception {
        // import X → ESM namespace import; NekoModuleResolver probes ./X.py / .js / index.* automatically.
        String js = py("import Item");
        assertTrue(js.contains("import * as Item from './Item';"), "import X → ESM namespace import: " + js);
        js = py("from utils import helper");
        assertTrue(js.contains("import { helper } from './utils';"), "from X import a → ESM named import: " + js);
        js = py("import Foo as Bar");
        assertTrue(js.contains("import * as Bar from './Foo';"), "import X as Y → ESM aliased namespace: " + js);
    }

    @Test
    void dottedImportMapsToRelativePath() throws Exception {
        // a.b.c → ./a/b/c (dotted package path → path segments); leaf segment is the local binding.
        String js = py("import pkg.helpers.math");
        assertTrue(js.contains("from './pkg/helpers/math'"), "dotted module → slash path: " + js);
        assertTrue(js.contains("import * as math"), "dotted import binds the leaf segment: " + js);
        js = py("from a.b import c");
        assertTrue(js.contains("import { c } from './a/b'"), "from a.b import c → named from ./a/b: " + js);
    }

    @Test
    void fromImportMultipleAndAlias() throws Exception {
        String js = py("from utils import a, b");
        assertTrue(js.contains("import { a, b } from './utils';"), "multiple names in one import: " + js);
        js = py("from utils import a as x, b");
        assertTrue(js.contains("import { a as x, b } from './utils';"), "aliased named import: " + js);
    }

    @Test
    void fromImportStarStillUnsupported() {
        // ESM cannot splat a namespace into the current scope, so 'from X import *' stays rejected.
        assertThrows(IllegalArgumentException.class, () -> py("from utils import *"));
    }

    @Test
    void moduleExportsDefinedTopLevelNames() throws Exception {
        // A .py module re-exports every top-level def/class/assign so siblings can import it.
        String js = py("def f():\n    return 1\nclass C:\n    pass\nx = 5");
        assertTrue(js.contains("export { f, C, x };"), "top-level def/class/assign names are exported: " + js);
    }

    @Test
    void bareExpressionScriptHasNoExportBlock() throws Exception {
        // A module that defines no names (e.g. a single expression) stays plain JS, not ESM.
        String js = py("2 + 3");
        assertFalse(js.contains("export"), "no defined names → no export block: " + js);
    }

    @Test
    void importsAreHoistedAboveStatements() throws Exception {
        String js = py("x = 1\nimport utils\ny = 2");
        int importIdx = js.indexOf("import * as utils");
        int stmtIdx = js.indexOf("var x = 1");
        assertTrue(importIdx >= 0 && stmtIdx >= 0, "both import and statement must be present: " + js);
        assertTrue(importIdx < stmtIdx, "import must precede statements: " + js);
    }

    @Test
    void raiseEmitsThrow() throws Exception {
        String js = py("raise ValueError('boom')");
        assertTrue(js.contains("throw "), "raise Expr → throw Expr: " + js);
        // raise MyErr(42) → throw new MyErr(42); except MyErr matches via instanceof, e binds the value.
        String src = """
                class MyErr:
                    def __init__(self, v):
                        self.v = v
                try:
                    raise MyErr(42)
                except MyErr as e:
                    e.v
                """;
        assertEquals(42, evalInt(src));
    }

    @Test
    void bareRaiseIsUnsupported() {
        assertThrows(IllegalArgumentException.class, () -> py("raise"));
    }

    @Test
    void multipleExceptClausesMatchInOrder() throws Exception {
        // except clauses lower to an instanceof chain; the first match wins, like Python.
        String src = """
                class A:
                    pass
                class B:
                    pass
                def classify(err):
                    try:
                        raise err
                    except A:
                        return 'a'
                    except B:
                        return 'b'
                classify(A()) + classify(B())
                """;
        assertEquals("ab", evalString(src));
    }

    @Test
    void unmatchedExceptionRethrowsToOuterCatch() throws Exception {
        // A thrown value matching no except clause is rethrown (Python semantics).
        String src = """
                got = 'none'
                class A:
                    pass
                class B:
                    pass
                try:
                    try:
                        raise A()
                    except B:
                        got = 'inner'
                except:
                    got = 'rethrown'
                got
                """;
        assertEquals("rethrown", evalString(src));
    }

    @Test
    void bareExceptCatchesEverything() throws Exception {
        // A bare except catches any thrown value (even a non-Error like 42).
        assertEquals(99, evalInt("try:\n    raise 42\nexcept:\n    99"));
    }

    @Test
    void exceptWithParenthesizedTypeTuple() throws Exception {
        // except (A, B) as e → e instanceof A || e instanceof B.
        String src = """
                class A:
                    pass
                class B:
                    pass
                try:
                    raise B()
                except (A, B) as e:
                    'matched'
                """;
        assertEquals("matched", evalString(src));
    }

    @Test
    void builtinExceptionNamesMapToPreludeClasses() throws Exception {
        // Builtin exception names now map to real classes from the exception prelude (no longer to
        // plain Error): `except Exception` matches instanceof Error (every prelude class extends
        // Error), and specific types match via __nekoExcIs (instanceof + JS-native Error .name).
        String js = py("try:\n    pass\nexcept Exception as e:\n    pass");
        assertTrue(js.contains("instanceof Error"), "Exception → instanceof Error: " + js);
        js = py("try:\n    pass\nexcept (ValueError, TypeError):\n    pass");
        assertTrue(js.contains("__nekoExcIs(__nekoErr, ValueError) || __nekoExcIs(__nekoErr, TypeError)"),
                "parenthesized builtin types map to __nekoExcIs disjuncts: " + js);
        assertTrue(js.contains("class Exception extends Error"),
                "prelude must define Exception extends Error before subclasses: " + js);
        assertTrue(js.contains("class ValueError extends Exception"),
                "prelude must define ValueError: " + js);
    }

    @Test
    void bareExceptMustBeLast() {
        assertThrows(IllegalArgumentException.class,
                () -> py("try:\n    pass\nexcept:\n    pass\nexcept ValueError:\n    pass"));
    }

    @Test
    void decoratorWrapsTopLevelFunction() throws Exception {
        // @double / def base → base = double(base); calling base() runs the wrapper.
        String src = """
                def double(f):
                    def g():
                        return f() + 1
                    return g
                @double
                def base():
                    return 41
                base()
                """;
        assertEquals(42, evalInt(src));
    }

    @Test
    void multipleDecoratorsApplyBottomUp() throws Exception {
        // @a / @b / def f → f = a(b(f)); nearest decorator (b) applied first.
        String src = """
                def add1(f):
                    return lambda: f() + 1
                def add10(f):
                    return lambda: f() + 10
                @add1
                @add10
                def base():
                    return 0
                base()
                """;
        assertEquals(11, evalInt(src));
    }

    @Test
    void classDecoratorWrapsClass() throws Exception {
        String src = """
                def tag(cls):
                    cls.tag = 'x'
                    return cls
                @tag
                class C:
                    def __init__(self):
                        self.v = 5
                C().v
                """;
        assertEquals(5, evalInt(src));
    }

    @Test
    void decoratorWithArgumentsIsRejected() {
        // The parser rejects @deco(...) call-form decorators (args would be silently dropped otherwise).
        assertThrows(IllegalArgumentException.class, () -> py("@deco(1)\ndef f():\n    pass"));
    }

    // ---- generators / yield ----

    @Test
    void generatorYieldsCollectedByList() throws Exception {
        // def g(): yield 1; yield 2 → function* g() {...}; list(g()) spreads the iterator.
        String src = """
                def g():
                    yield 10
                    yield 20
                list(g())[1]
                """;
        String js = py(src);
        assertTrue(js.contains("function* g"), "yield makes the function a generator: " + js);
        assertTrue(js.contains("yield 20"), "yield emits a JS yield: " + js);
        assertEquals(20, evalInt(src));
    }

    @Test
    void generatorIteratedInForLoop() throws Exception {
        String src = """
                def g():
                    yield 1
                    yield 2
                    yield 3
                total = 0
                for v in g():
                    total += v
                total
                """;
        assertEquals(6, evalInt(src));
    }

    @Test
    void generatorWithLoopBody() throws Exception {
        // yield i*i for i in range(4) → 0,1,4,9; index [2] = 4.
        String src = """
                def squares(n):
                    for i in range(n):
                        yield i * i
                list(squares(4))[2]
                """;
        assertEquals(4, evalInt(src));
    }

    @Test
    void yieldFromDelegatesToInnerGenerator() throws Exception {
        // yield from delegates to another iterable: b() yields 1,2 then 3.
        String src = """
                def a():
                    yield 1
                    yield 2
                def b():
                    yield from a()
                    yield 3
                len(list(b()))
                """;
        String js = py(src);
        assertTrue(js.contains("yield* "), "yield from → JS yield*: " + js);
        assertEquals(3, evalInt(src));
    }

    @Test
    void generatorExpressionYieldsLazily() throws Exception {
        String src = "sum(x * x for x in range(4))";
        String js = py(src);
        assertTrue(js.contains("function*"), "generator expression → function*: " + js);
        assertEquals(14, evalInt(src));
        assertEquals(3, evalInt("list(x for x in range(10) if x % 3 == 0)[1]"));
        assertTrue(evalBool("any(x > 2 for x in [1, 2, 3])"));
    }

    // ---- extended builtins ----

    @Test
    void isinstanceAndType() throws Exception {
        String src = """
                class C:
                    pass
                class D:
                    pass
                c = C()
                isinstance(c, C) and not isinstance(c, D)
                """;
        assertTrue(evalBool(src));
        // type(x) → x.constructor; instances of the same class share a constructor
        assertTrue(evalBool("class K:\n    pass\nK().constructor is K().constructor"));
    }

    @Test
    void isinstanceWithBuiltinExceptionNames() throws Exception {
        // Builtin exception names resolve to prelude classes, so isinstance checks the real class
        // hierarchy (ValueError extends Exception; KeyError extends LookupError) and falls back to
        // a JS-native Error .name match for errors thrown by the JS runtime itself.
        String js = py("isinstance(ValueError('x'), ValueError)");
        assertTrue(js.contains("__nekoExcIs"), "builtin exception isinstance → __nekoExcIs: " + js);
        assertTrue(evalBool("isinstance(ValueError('x'), ValueError)"));
        assertTrue(evalBool("isinstance(ValueError('x'), (ValueError, TypeError))"));
        assertTrue(evalBool("isinstance(ValueError('x'), [ValueError, TypeError])"));
        assertFalse(evalBool("isinstance(1, ValueError)"));
        // follows the prelude hierarchy, not a blanket Error mapping
        assertTrue(evalBool("isinstance(ValueError('x'), Exception)"));
        assertFalse(evalBool("isinstance(ValueError('x'), KeyError)"));
        assertTrue(evalBool("isinstance(KeyError('k'), LookupError)"));
    }

    @Test
    void isinstanceBuiltinTypes() throws Exception {
        // Lists and tuples share JS arrays; sets and frozensets share JS Set.
        assertTrue(evalBool("isinstance(1, int)"));
        assertTrue(evalBool("isinstance(True, int)"));       // Python: bool is a subclass of int
        assertTrue(evalBool("isinstance(1.5, float)"));
        assertTrue(evalBool("isinstance(5, float)"));        // int and float are both JS number
        assertTrue(evalBool("isinstance('a', str)"));
        assertTrue(evalBool("isinstance(True, bool)"));
        assertTrue(evalBool("isinstance([1], list)"));
        assertTrue(evalBool("isinstance({'a': 1}, dict)"));
        assertTrue(evalBool("isinstance({1, 2}, set)"));
        assertTrue(evalBool("isinstance({1, 2}, frozenset)"));
        assertTrue(evalBool("isinstance((1, 2), tuple)"));
        // negatives
        assertFalse(evalBool("isinstance('a', int)"));
        assertFalse(evalBool("isinstance(1.5, int)"));
        assertFalse(evalBool("isinstance(1, str)"));
        assertFalse(evalBool("isinstance(1, bool)"));
        assertFalse(evalBool("isinstance('a', float)"));
        assertFalse(evalBool("isinstance('a', list)"));
        assertFalse(evalBool("isinstance({'a': 1}, list)"));
        assertFalse(evalBool("isinstance([1], dict)"));
        assertFalse(evalBool("isinstance({'a': 1}, set)"));
        assertFalse(evalBool("isinstance({1, 2}, dict)"));
        // An instance of a user class is not a dict; the probe checks constructor === Object to recognize an
        // object literal
        assertFalse(evalBool("class C:\n    pass\nisinstance(C(), dict)"));
        // Probes are emitted on demand: they are injected only when a type position references a built-in
        // type name, so isinstance with a user class does not pull in the prelude
        String js = py("isinstance(x, str)");
        assertTrue(js.contains("__nekoPyIsStr"), "builtin type isinstance routes to a probe: " + js);
        assertFalse(py("class C:\n    pass\nisinstance(C(), C)").contains("__nekoPyIsStr"),
                "user-class isinstance must not pull in the type prelude");
    }

    @Test
    void isinstanceTupleMixed() throws Exception {
        // An (int, str) tuple: each name in the disjunction routes on its own (int to its probe, str to its
        // probe)
        assertTrue(evalBool("isinstance(5, (int, str))"));
        assertTrue(evalBool("isinstance('a', (int, str))"));
        assertFalse(evalBool("isinstance(1.5, (int, str))"));   // Neither an integer nor a string
// Mixed exception class and built-in type name: the exact class-path check __nekoExcIs and the
// probe share one disjunction
        String mixed = """
                try:
                    raise ValueError('boom')
                except Exception as e:
                    isinstance(e, (ValueError, str))
                """;
        assertTrue(evalBool(mixed));
        assertFalse(evalBool("""
                try:
                    raise ValueError('boom')
                except Exception as e:
                    isinstance(e, (KeyError, int))
                """));
        String js = py("isinstance(ValueError('x'), (ValueError, str))");
        assertTrue(java.util.regex.Pattern.compile("__nekoExcIs\\((\\w+), ValueError\\) \\|\\| __nekoPyIsStr\\(\\1\\)")
                .matcher(js).find(), js);
        assertEquals(js.indexOf("new ValueError(\"x\")"), js.lastIndexOf("new ValueError(\"x\")"), js);
    }

    @Test
    void hexOctBinRepr() throws Exception {
        assertEquals("0xff", evalString("hex(255)"));
        assertEquals("-0x1", evalString("hex(-1)"));
        assertEquals("0o17", evalString("oct(15)"));
        assertEquals("0b1010", evalString("bin(10)"));
        assertEquals("\"hi\"", evalString("repr('hi')"));
    }

    @Test
    void roundAndDivmod() throws Exception {
        assertEquals(4, evalInt("round(3.6)"));
        assertEquals(314, evalInt("round(3.1415, 2) * 100"));
        assertEquals(3, evalInt("divmod(17, 5)[0]"));
        assertEquals(2, evalInt("divmod(17, 5)[1]"));
    }

    @Test
    void mapFilterReversedZip() throws Exception {
        // map/filter take the function first (like Python); reversed/zip return arrays.
        assertEquals(4, evalInt("list(map(lambda x: x * 2, [1, 2]))[1]"));
        assertEquals(2, evalInt("len(list(filter(lambda x: x > 1, [1, 2, 3])))"));
        assertEquals(3, evalInt("list(reversed([1, 2, 3]))[0]"));
        assertEquals(2, evalInt("len(list(zip([1, 2], [3, 4])))"));
    }

    @Test
    void formatBuiltinUsesHelper() throws Exception {
        String js = py("format(3.14159, '.2f')");
        assertTrue(js.contains("__nekoFmt"), "format() reuses the format helper: " + js);
        assertEquals("3.14", evalString("format(3.14159, '.2f')"));
    }

    @Test
    void sumAnyAllAcceptIterables() throws Exception {
        String src = """
                def g():
                    yield 1
                    yield 2
                    yield 3
                sum(g())
                """;
        assertEquals(6, evalInt(src));
        assertTrue(evalBool("any([0, 0, 2])"));
        assertTrue(evalBool("all([1, 1])"));
    }

    // ---- match / case (structural pattern matching) ----

    @Test
    void matchLiteralAndWildcard() throws Exception {
        String src = """
                def classify(n):
                    match n:
                        case 0:
                            return 'zero'
                        case 1 | 2 | 3:
                            return 'low'
                        case _:
                            return 'other'
                classify(0) + classify(2) + classify(9)
                """;
        assertEquals("zerolowother", evalString(src));
    }

    @Test
    void matchCaptureAndGuard() throws Exception {
        String src = """
                def sign(n):
                    match n:
                        case 0:
                            return 'Z'
                        case x if x > 0:
                            return 'P'
                        case x:
                            return 'N'
                sign(0) + sign(5) + sign(-3)
                """;
        assertEquals("ZPN", evalString(src));
    }

    @Test
    void matchSequencePattern() throws Exception {
        // head([]) returns 'empty', head([7,8,9]) returns 7 — str() wraps the int because
        // Python's + never implicitly converts a non-str operand (TypeError, now faithful).
        String src = """
                def head(xs):
                    match xs:
                        case []:
                            return 'empty'
                        case [first, *rest]:
                            return first
                head([]) + str(head([7, 8, 9]))
                """;
        assertEquals("empty7", evalString(src));
    }

    @Test
    void matchMappingPattern() throws Exception {
        String src = """
                def name_of(d):
                    match d:
                        case {'name': n, **rest}:
                            return n
                        case _:
                            return 'unknown'
                name_of({'name': 'neko', 'age': 2}) + name_of({'x': 1})
                """;
        assertEquals("nekounknown", evalString(src));
    }

    @Test
    void matchClassPattern() throws Exception {
        String src = """
                class Point:
                    def __init__(self, x, y):
                        self.x = x
                        self.y = y
                def describe(p):
                    match p:
                        case Point(x=0, y=0):
                            return 'origin'
                        case Point(x=px):
                            return 'x=' + str(px)
                        case _:
                            return 'other'
                describe(Point(0, 0)) + '|' + describe(Point(5, 0))
                """;
        assertEquals("origin|x=5", evalString(src));
    }

    @Test
    void matchIsSoftKeywordAsIdentifier() throws Exception {
        // 'match' used as a variable name must not be mistaken for a match-statement.
        assertEquals(5, evalInt("match = 5\nmatch"));
    }

    // ---- attribute builtins ----

    @Test
    void getattrHasattrSetattr() throws Exception {
        String src = """
                class C:
                    def __init__(self):
                        self.x = 5
                c = C()
                a = getattr(c, 'x')
                setattr(c, 'y', 9)
                b = getattr(c, 'missing', 7)
                h = hasattr(c, 'y')
                str(a) + str(c.y) + str(b) + str(h)
                """;
        assertEquals("597True", evalString(src));
    }

    @Test
    void iterNextOverIterator() throws Exception {
        // next(it) / iter(x) interop with generators (GraalJS iterators).
        String src = """
                def g():
                    yield 1
                    yield 2
                it = iter(g())
                next(it) + next(it)
                """;
        assertEquals(3, evalInt(src));
    }

    // ---- @classmethod / @property ----

    @Test
    void classmethodReceivesClass() throws Exception {
        String src = """
                class Counter:
                    @classmethod
                    def reveal(cls):
                        return cls
                Counter.reveal() is Counter
                """;
        String js = py(src);
        assertTrue(js.contains("static reveal()"), "@classmethod → static method: " + js);
        assertTrue(evalBool(src));
    }

    @Test
    void propertyActsAsGetter() throws Exception {
        String src = """
                class Rect:
                    def __init__(self, w, h):
                        self.w = w
                        self.h = h
                    @property
                    def area(self):
                        return self.w * self.h
                Rect(3, 4).area
                """;
        String js = py(src);
        assertTrue(js.contains("get area()"), "@property → getter: " + js);
        assertEquals(12, evalInt(src));
    }

    // ---- for/else & while/else ----

    @Test
    void forElseRunsWhenNoBreak() throws Exception {
        // else runs if the loop finishes without break (the canonical "not found" pattern).
        String src = """
                def find(xs, target):
                    for x in xs:
                        if x == target:
                            return 'found'
                    else:
                        return 'missing'
                find([1, 2, 3], 2) + find([1, 2, 3], 9)
                """;
        assertEquals("foundmissing", evalString(src));
    }

    @Test
    void forElseSkippedOnBreak() throws Exception {
        // An explicit break in the body suppresses the else.
        String src = """
                state = ''
                for i in range(5):
                    if i == 2:
                        break
                else:
                    state = 'completed'
                state + '|' + str(i)
                """;
        // break at i==2 → state stays '' ; i is 2 → '|2'
        assertEquals("|2", evalString(src));
    }

    @Test
    void whileElseRunsWhenConditionFails() throws Exception {
        String src = """
                n = 0
                while n < 3:
                    n += 1
                else:
                    n = 100
                n
                """;
        assertEquals(100, evalInt(src));
    }

    @Test
    void whileElseSkippedOnBreak() throws Exception {
        String src = """
                n = 0
                hit = 'no'
                while n < 10:
                    n += 1
                    if n == 2:
                        break
                else:
                    hit = 'yes'
                hit
                """;
        assertEquals("no", evalString(src));
    }

    // ---- iterable unpacking (*args / **kw / [1,*xs] / {**a}) ----

    @Test
    void starredCallArgsSpread() throws Exception {
        // f(*args) → f(...args); previously the '*' was silently dropped (bug).
        String src = """
                def add(a, b, c):
                    return a + b + c
                nums = [10, 20, 30]
                add(*nums)
                """;
        String js = py(src);
        assertTrue(js.contains("...nums"), "f(*args) → spread: " + js);
        assertEquals(60, evalInt(src));
        assertEquals(6, evalInt("max(*[1, 2, 3], *[4, 5, 6])"));   // multiple *spreads
    }

    @Test
    void dictSpreadKwargsMerge() throws Exception {
        // f(**a, b=2) → trailing object merges the spread + explicit kwargs.
        String src = """
                def g(**kw):
                    return kw
                base = {'x': 1, 'y': 2}
                g(**base, z=3)['z'] + g(**base, z=3)['x']
                """;
        assertEquals(4, evalInt(src));
    }

    @Test
    void listAndDictLiteralSpread() throws Exception {
        assertEquals(10, evalInt("sum([1, *[2, 3], 4])"));
        // {**a, **b} merges; 'c' present in both → later spread (b) overrides
        String src = "d = {**{'a': 1, 'c': 9}, **{'b': 2, 'c': 5}}\nd['a'] + d['b'] + d['c']";
        assertEquals(8, evalInt(src));
    }

    @Test
    void minMaxSortedWithKey() throws Exception {
        // key= picks the extremum / orders by a function.
        assertEquals("ccc", evalString("max(['bb', 'a', 'ccc'], key=lambda s: len(s))"));
        assertEquals("a", evalString("min(['bb', 'a', 'ccc'], key=lambda s: len(s))"));
        // sorted by key=-x ascending → keys -3,-2,-1 → x 3,2,1 → [0]=3
        assertEquals(3, evalInt("sorted([3, 1, 2], key=lambda x: -x)[0]"));
    }

    // ---- assert / del / walrus / annotations / try-else / bare raise ----

    @Test
    void assertPassesAndFails() throws Exception {
        assertEquals(1, evalInt("assert True\n1"));
        // assert False raises → caught by bare except (Error mapping)
        assertEquals(99, evalInt("try:\n    assert False\nexcept:\n    99"));
        // assert with message
        String src = """
                try:
                    assert 1 == 2, 'mismatch'
                except Exception as e:
                    e.message
                """;
        // JS Error carries .message; AssertionError maps to Error
        assertEquals("mismatch", evalString(src));
    }

    @Test
    void delRemovesDictKey() throws Exception {
        // del d[k] → delete d[k]; subsequent get returns undefined → default 0.
        String src = """
                d = {'a': 1, 'b': 2}
                del d['a']
                d.get('a', 0)
                """;
        assertEquals(0, evalInt(src));
    }

    @Test
    void delNameIsUnsupported() {
        // `delete x;` is a SyntaxError in ESM strict mode (and JS var bindings cannot be unbound),
        // so del on a plain name is a compile-time error; only del d[k] / del obj.attr are supported.
        assertThrows(IllegalArgumentException.class, () -> py("x = 1\ndel x"));
    }

    @Test
    void delAttributeStillWorks() throws Exception {
        // del obj.attr → delete obj.attr; (valid in strict mode, unlike `delete name`).
        String src = """
                o = {'a': 1, 'b': 2}
                del o.a
                o.get('a', 0)
                """;
        assertEquals(0, evalInt(src));
    }

    @Test
    void walrusAssignsAndYields() throws Exception {
        // (n := 5) assigns n and yields 5; n is 5 afterwards.
        String src = """
                (n := 5)
                n + n
                """;
        String js = py(src);
        assertTrue(js.contains("(n = 5)"), "walrus → (name = value): " + js);
        assertEquals(10, evalInt(src));
    }

    @Test
    void walrusInComprehension() throws Exception {
        // capture length once per item via walrus, reuse in the filter and element.
        String src = "len([y for s in ['a', 'bb', 'ccc'] if (y := len(s)) > 1])";
        assertEquals(2, evalInt(src));   // 'bb'(2), 'ccc'(3) pass; 'a'(1) filtered
    }

    @Test
    void variableAnnotationIsErased() throws Exception {
        // x: int = 5 lowers to a plain assignment; the annotation is discarded.
        String src = "x: int = 5\nx";
        String js = py(src);
        assertFalse(js.contains("int"), "annotation must be erased: " + js);
        assertEquals(5, evalInt(src));
    }

    @Test
    void tryElseRunsWhenNoException() throws Exception {
        // else runs only when the try body flows off the end without an exception (NOT via return,
        // which would skip it — matching Python semantics).
        String src = """
                def classify(x):
                    result = ''
                    try:
                        if x < 0:
                            raise ValueError('neg')
                        result = 'ok'
                    except ValueError:
                        result = 'err'
                    else:
                        result = 'else'
                    return result
                classify(5) + classify(-1)
                """;
        // x=5: no raise, flows off end → else runs ('else'); x=-1: raised+handled → 'err' → 'elseerr'
        assertEquals("elseerr", evalString(src));
    }

    @Test
    void bareRaiseRethrows() throws Exception {
        // bare raise inside except rethrows the current exception to the outer catch.
        String src = """
                log = ''
                try:
                    try:
                        raise ValueError('inner')
                    except ValueError:
                        log = 'caught'
                        raise
                except:
                    log + ':rethrown'
                """;
        assertEquals("caught:rethrown", evalString(src));
    }

    // ---- f-string format specifiers & conversions ----

    @Test
    void fStringFixedPointFormat() throws Exception {
        assertEquals("3.14", evalString("f'{3.14159:.2f}'"));
        assertEquals("3.1", evalString("f'{3.14:.1f}'"));
        assertEquals("25%", evalString("f'{0.25:.0%}'"));
    }

    @Test
    void fStringWidthAndAlignment() throws Exception {
        assertEquals("    hi", evalString("f'{\"hi\":>6}'"));
        assertEquals("hi    ", evalString("f'{\"hi\":<6}'"));
        assertEquals("  hi  ", evalString("f'{\"hi\":^6}'"));
        assertEquals("00000042", evalString("f'{42:08d}'"));
    }

    @Test
    void fStringBaseAndThousands() throws Exception {
        assertEquals("ff", evalString("f'{255:x}'"));
        assertEquals("FF", evalString("f'{255:X}'"));
        assertEquals("1,234", evalString("f'{1234:,}'"));
        assertEquals("1010", evalString("f'{10:b}'"));
    }

    @Test
    void fStringConversionAndPrecision() throws Exception {
        assertEquals("hel", evalString("f'{\"hello\":.3}'"));
        // !r conversion → JSON.stringify on a string yields a quoted form
        assertTrue(evalString("f'{\"abc\"!r}'").contains("abc"));
    }

    @Test
    void fStringPlainInterpolationUnchanged() throws Exception {
        // No spec → still a plain template literal, no __nekoFmt helper needed.
        String js = py("f'{1 + 1}'");
        assertFalse(js.contains("__nekoFmt"), "plain f-string must not need the format helper: " + js);
        assertEquals("2", evalString("f'{1 + 1}'"));
    }

    // ---- slicing with arbitrary step ----

    @Test
    void positiveStepEveryOther() throws Exception {
        assertEquals(9, evalInt("sum([1, 2, 3, 4, 5][::2])"));
        assertEquals("aceg", evalString("'abcdefgh'[::2]"));
        assertEquals(2, evalInt("len([1, 2, 3, 4, 5][1::2])"));
        assertEquals("bd", evalString("'abcdef'[1:5:2]"));
    }

    @Test
    void negativeStepReversesAndSkips() throws Exception {
        assertEquals(5, evalInt("[1, 2, 3, 4, 5][::-2][0]"));
        assertEquals("dcb", evalString("'abcde'[3:0:-1]"));
        assertEquals("cba", evalString("'abc'[::-1]"));
    }

    // ---- **kwargs / keyword call args ----

    @Test
    void kwargsCollectedIntoDict() throws Exception {
        // def f(**kw): kw → keyword args gather into the kw dict.
        String src = """
                def f(**kw):
                    return kw
                f(a=1, b=2)['b']
                """;
        assertEquals(2, evalInt(src));
    }

    @Test
    void kwargsAlongsidePositionalAndDefaults() throws Exception {
        // positional beats keyword beats default; remaining kwargs land in the kw dict.
        String src = """
                def g(x, y=10, *rest, **kw):
                    return str(x) + str(y) + str(len(rest)) + str(kw.get('z'))
                g(1, y=2, z=5, w=9)
                """;
        // x=1 (positional), y=2 (keyword, beats default 10), rest=[] (0), kw={'z':5,'w':9}; z→5
        assertEquals("1205", evalString(src));
    }

    @Test
    void kwargsClassInitAndMethod() throws Exception {
        // A class whose __init__ declares **kwargs; constructed and called with keyword args.
        String src = """
                class Bag:
                    def __init__(self, **items):
                        self.items = items
                    def total(self, **opts):
                        s = 0
                        for k in self.items.keys():
                            s += self.items[k]
                        return s + opts.get('bonus', 0)
                b = Bag(apple=1, banana=2)
                b.total(bonus=10)
                """;
        // items apple=1, banana=2 → 3; bonus=10 → 13
        assertEquals(13, evalInt(src));
    }

    @Test
    void knownSignatureAllowsOnlyItsDeclaredKeywords() throws Exception {
        assertEquals(1, evalInt("def f(a):\n    return a\nf(a=1)"));
        assertThrows(IllegalArgumentException.class, () -> py("def f(a):\n    return a\nf(b=1)"));
        assertThrows(IllegalArgumentException.class, () -> py("def f(a):\n    return a\nf(2, a=1)"));
    }

    @Test
    void superWithKwargsIsRejected() {
        // super().__init__(a=1) used to silently drop the kwarg; kwargs-to-super is unsupported
        // (JS super() takes positionals only) → clear compile-time error instead of wrong behaviour.
        String src = """
                class A:
                    def __init__(self, a):
                        self.a = a
                class B(A):
                    def __init__(self):
                        super().__init__(a=1)
                """;
        assertThrows(IllegalArgumentException.class, () -> py(src));
    }

    @Test
    void printAndSortedKwargsStillWork() throws Exception {
        // Regression: print(sep=) / sorted(reverse=) keep their special-cased handling.
        assertEquals(3, evalInt("sorted([3, 1, 9, 2], reverse=False)[2]"));
        String js = py("print(a, b, sep=':')");
        assertTrue(js.contains(".join(\":\")"), js);
    }

    // ---- multi-clause comprehensions (nested for / multiple if) ----

    @Test
    void nestedForClausesFlatten() throws Exception {
        // [(i,j) for i in range(2) for j in range(2)] → 4 pairs; len 4.
        String src = "len([(i, j) for i in range(2) for j in range(2)])";
        String js = py(src);
        assertTrue(js.contains("for (var i of ") && js.contains("for (var j of "), js);
        assertEquals(4, evalInt(src));
    }

    @Test
    void nestedForSumProducts() throws Exception {
        // sum of i*j over a 3x3 table = 36
        String src = "sum([i * j for i in range(1, 4) for j in range(1, 4)])";
        assertEquals(36, evalInt(src));
    }

    @Test
    void multipleIfGuardsInOneFor() throws Exception {
        // [x for x in range(20) if x % 2 == 0 if x % 3 == 0] → 0,6,12,18; len 4
        String src = "len([x for x in range(20) if x % 2 == 0 if x % 3 == 0])";
        String js = py(src);
        assertEquals(2, js.lines().filter(line -> line.contains("if (__nekoTruthy(")).count(), js);
        assertEquals(4, evalInt(src));
    }

    @Test
    void nestedForWithIfGuards() throws Exception {
        // pythagorean triples with hypotenuse < 6: (3,4,5) only → 1
        String src = """
                len([(a, b, c) for a in range(1, 6) for b in range(a, 6) for c in range(b, 6)
                     if a * a + b * b == c * c])
                """;
        assertEquals(1, evalInt(src));
    }

    @Test
    void dictCompWithNestedFor() throws Exception {
        // {'k'+i+j: 1 for i in range(2) for j in range(2)} → 4 entries "k00","k01","k10","k11"
        // (prefix avoids JS object integer-key reordering so insertion order is preserved)
        String src = "d = {'k' + str(i) + str(j): 1 for i in range(2) for j in range(2)}\nlist(d.keys())[0] + list(d.keys())[3]";
        String js = py(src);
        assertTrue(js.contains("Object.fromEntries"), js);
        assertEquals("k00k11", evalString(src));
    }

    // ---- with statement (context managers) ----

    @Test
    void withBindsValueAndRunsExit() throws Exception {
        // A Python-style context manager: __enter__ returns self, __exit__ runs in finally.
        String src = """
                class CM:
                    def __init__(self):
                        self.entered = False
                        self.exited = False
                    def __enter__(self):
                        self.entered = True
                        return self
                    def __exit__(self):
                        self.exited = True
                cm = CM()
                with cm as obj:
                    obj.entered
                cm.entered and cm.exited
                """;
        String js = py(src);
        assertTrue(js.contains("try {") && js.contains("} finally {"), "with → try/finally: " + js);
        assertTrue(evalBool(src));
    }

    @Test
    void withWithoutManagerJustBinds() throws Exception {
        // No __enter__/__exit__ → the context value is bound as-is (the common binding case).
        String src = """
                with {'a': 1, 'b': 2} as d:
                    d['b']
                """;
        assertEquals(2, evalInt(src));
    }

    @Test
    void withMultipleItemsNest() throws Exception {
        // with a as x, b as y: → nested acquire/release; both exits run.
        String src = """
                log = []
                class CM:
                    def __init__(self, tag):
                        self.tag = tag
                    def __enter__(self):
                        log.append(self.tag + 'in')
                        return self.tag
                    def __exit__(self):
                        log.append(self.tag + 'out')
                with CM('a') as x, CM('b') as y:
                    log.append(x + y)
                log[0] + log[1] + log[2] + log[3] + log[4]
                """;
        // ain, bin, ab, bout, aout → "ainbinabboutaout"
        assertEquals("ainbinabboutaout", evalString(src));
    }

    @Test
    void withBodyReturnPropagates() throws Exception {
        // return inside with must return from the enclosing function (not be trapped by the lowering).
        String src = """
                class CM:
                    def __enter__(self):
                        return self
                    def __exit__(self):
                        pass
                def f():
                    with CM() as c:
                        return 42
                    return 0
                f()
                """;
        assertEquals(42, evalInt(src));
    }

    // ---- Python syntax and expressions ----

    @Test
    void blockMayStartWithBlankOrCommentLine() throws Exception {
        assertEquals(5, evalInt("def f():\n\n    return 5\nf()"));
        assertEquals(5, evalInt("def f():\n    # a comment\n    return 5\nf()"));
    }

    @Test
    void backslashLineContinuation() throws Exception {
        assertEquals(3, evalInt("1 + \\\n    2"));
    }

    @Test
    void chainedComparison() throws Exception {
        assertTrue(evalBool("1 < 2 < 3"));
        assertFalse(evalBool("3 < 2 < 1"));
        assertTrue(evalBool("0 <= 0 <= 10"));
    }

    @Test
    void comparisonChainsReuseTheMiddleValueAndShortCircuitOnListMismatch() throws Exception {
        assertEquals("[False, True, [1, 3, 4]]", evalString("""
                calls = []
                def mark(number, value):
                    calls.append(number)
                    return value
                xs = [1]
                miss = xs == mark(1, [2]) == mark(2, xs)
                hit = xs == mark(3, xs) == mark(4, xs)
                str([miss, hit, calls])
                """));
    }

    @Test
    void chainedMembershipRoutesThroughNekoIn() throws Exception {
        // a in b in c becomes (a in b) && (b in c). The second membership test in the chain must go through
        // __nekoIn too: a bare JS `in` throws TypeError for a string or dict right operand at runtime
        // and skips the hasOwnProperty semantics for dict keys.
        String js = py("'a' in 'abc' in ['abc']");
        assertTrue(js.contains("__nekoIn(\"a\", \"abc\")"), "首段 in 必须经 __nekoIn: " + js);
        assertTrue(js.contains("__nekoIn(\"abc\", [\"abc\"])"), "链式第二段 in 必须也经 __nekoIn: " + js);
        assertTrue(evalBool("'a' in 'abc' in ['abc']"));   // Both segments are true
        assertFalse(evalBool("'z' in 'abc' in ['abc']"));  // The first segment is false, so the chain short-circuits to False
// Dict form: x in d1 in d2 becomes (x in d1) && (d1 in d2), and both segments use the dict key
// check in __nekoIn
        assertFalse(evalBool("'a' in {'a': 1} in {'a': 1}"));
    }

    @Test
    void negativeIndex() throws Exception {
        assertEquals(30, evalInt("[10, 20, 30][-1]"));
        assertEquals(20, evalInt("[10, 20, 30][-2]"));
        assertEquals("c", evalString("'abc'[-1]"));
    }

    @Test
    void fStringWithSpecialCharsInInterpolation() throws Exception {
        // ':' inside a quoted string within an interpolation must not terminate it
        assertEquals("a:b", evalString("f\"{'a:b'}\""));
    }

    @Test
    void trailingCommaInCallAndLiteral() throws Exception {
        assertEquals(6, evalInt("sum([1, 2, 3,])"));
    }

    @Test
    void moreBuiltinsAndKwargs() throws Exception {
        assertTrue(evalBool("any([0, 0, 10])"));
        assertTrue(evalBool("all([1, 1, 1])"));
        assertFalse(evalBool("all([1, 0, 1])"));
        assertEquals(3, evalInt("sorted([3, 1, 2], reverse=True)[0]"));
        String js = py("print(a, b, sep=':')");
        assertTrue(js.contains(".join(\":\")"), "print sep kwarg → join: " + js);
    }

    @Test
    void slicing() throws Exception {
        assertEquals(2, evalInt("[1, 2, 3, 4][1:3][0]"));
        assertEquals(3, evalInt("sum([1, 2, 3, 4][:2])"));
        assertEquals("el", evalString("'hello'[1:3]"));
        assertEquals("cba", evalString("'abc'[::-1]"));
        assertEquals(3, evalInt("[1, 2, 3][::-1][0]"));
    }

    @Test
    void methodMappings() throws Exception {
        assertEquals("hi", evalString("'HI'.lower()"));
        assertEquals("HI", evalString("'hi'.upper()"));
        assertEquals("x", evalString("'  x  '.strip()"));
        assertEquals(3, evalInt("len('a,b,c'.split(','))"));
        assertEquals("xbc", evalString("'abc'.replace('a', 'x')"));
        assertEquals(2, evalInt("len({'a': 1, 'b': 2}.keys())"));
        assertEquals(2, evalInt("{'a': 1, 'b': 2}.get('b')"));
        assertEquals(9, evalInt("{'a': 1}.get('z', 9)"));
    }

    @Test
    void dictAndSetComprehensions() throws Exception {
        assertEquals(4, evalInt("{str(x): x * x for x in range(3)}.get('2')"));
        assertEquals(3, evalInt("len(list({x * 2 for x in range(3)}))"));
    }

    @Test
    void tryExcept() throws Exception {
        String src = """
                try:
                    a = None
                    b = a.foo
                except:
                    b = 99
                b
                """;
        String js = py(src);
        assertTrue(js.contains("try {") && js.contains("} catch"), "try/except → try/catch: " + js);
        assertEquals(99, evalInt(src));
    }

    @Test
    void tryExceptWithBoundName() throws Exception {
        String src = """
                caught = False
                try:
                    None.foo
                except Exception as e:
                    caught = True
                caught
                """;
        assertTrue(evalBool(src));
    }

    @Test
    void dictIndexing() throws Exception {
        String src = """
                d = {'a': 1, 'b': 2}
                d['b']
                """;
        assertEquals(2, evalInt(src));
    }

    @Test
    void ternaryExpression() throws Exception {
        String src = """
                x = 5
                'big' if x > 3 else 'small'
                """;
        assertEquals("big", evalString(src));
        assertEquals("small", evalString(src.replace("x = 5", "x = 1")));
    }

    @Test
    void membershipAndBoolean() throws Exception {
        assertTrue(evalBool("3 in [1, 2, 3]"));
        assertFalse(evalBool("5 in [1, 2, 3]"));
        assertTrue(evalBool("not False"));
        assertTrue(evalBool("True and 1 < 2"));
    }

    // ---- truthiness, operators, exceptions and dictionaries ----

    @Test
    void emptyContainerIsFalsyInConditions() throws Exception {
        // Python truthiness: [] / {} are falsy even though JS arrays/objects are always truthy;
        // `if not []` must take the truthy branch, and the "" / 0 / None scalars stay falsy.
        String src = """
                hits = []
                if not []:
                    hits.append('list')
                if not {}:
                    hits.append('dict')
                if []:
                    hits.append('WRONG')
                if not '' and not 0 and not None:
                    hits.append('scalars')
                str(hits)
                """;
        String js = py(src);
        assertTrue(js.contains("__nekoTruthy"), "conditions must go through __nekoTruthy: " + js);
        assertEquals("[list, dict, scalars]", evalString(src));
    }

    @Test
    void moduloFollowsDivisorSign() throws Exception {
        // Python % keeps the divisor's sign; JS % keeps the dividend's (JS: -7 % 2 == -1). The
        // __nekoMod helper normalizes both directions.
        assertEquals(1, evalInt("(-7) % 2"));
        assertEquals(-1, evalInt("7 % -2"));
        String js = py("(-7) % 2");
        assertTrue(js.contains("__nekoMod"), "mod must go through __nekoMod: " + js);
    }

    @Test
    void equalityIsStrictNoTypeCoercion() throws Exception {
        // String and numeric operands do not compare equal.
        assertFalse(evalBool("\"1\" == 1"));
        assertTrue(evalBool("\"1\" != 1"));
        assertTrue(evalBool("1 == 1"));
        String js = py("\"1\" == 1");
        assertTrue(js.contains("__nekoEqual(\"1\", 1)"), js);
    }

    @Test
    void sequenceRepetitionOperator() throws Exception {
        // [0] * 4 → [0,0,0,0] and "ab" * 3 → "ababab" (JS * on arrays/strings is silent NaN/0);
        // plain numeric multiply must still work.
        assertEquals("[0, 0, 0, 0]", evalString("str([0] * 4)"));
        assertEquals("ababab", evalString("\"ab\" * 3"));
        assertEquals(12, evalInt("3 * 4"));
        assertEquals(6, evalInt("len([1, 2] * 3)"));   // [1,2,1,2,1,2]
    }

    @Test
    void listConcatenation() throws Exception {
        // [1,2] + [3] gives [1,2,3]. JS + silently joins two arrays into "1,23", so concatenation must go
        // through __nekoAdd. The expression [0]*2 + [1] mixes repetition and concatenation.
        assertEquals("[1, 2, 3]", evalString("str([1, 2] + [3])"));
        String aug = """
                xs = [1, 2]
                ys = [3]
                xs += ys
                str(xs)
                """;
        assertEquals("[1, 2, 3]", evalString(aug));
        assertEquals("[0, 0, 1]", evalString("str([0] * 2 + [1])"));
        String js = py("[1, 2] + [3]");
        assertTrue(js.contains("__nekoAdd([1, 2], [3])"), "+ must route through __nekoAdd: " + js);
    }

    @Test
    void listAugmentedAdditionPreservesAliasesAndEvaluatesTheSlotOnce() throws Exception {
        assertEquals("[True, [1, 2], [1, 2, 3]]", evalString("""
                calls = []
                rows = [[1]]
                seen = rows[0]
                def mark(number, value):
                    calls.append(number)
                    return value
                mark(1, rows)[mark(2, 0)] += mark(3, [2])
                str([rows[0] is seen, seen, calls])
                """));
        assertEquals("[[1, 2, 1, 2], [1, 2, 1, 2, 3], False]", evalString("""
                values = [1, 2]
                seen = values
                values += values
                values = values + [3]
                str([seen, values, seen is values])
                """));
        assertEquals("[1, 2, 3]", evalString("xs = [1]\nxs += range(2, 4)\nstr(xs)"));
        assertEquals("ab", evalString("s = 'a'\ns += 'b'\ns"));
    }

    @Test
    void stringConcatIsLegal() throws Exception {
        // str + str is legal in Python and means concatenation, so the helper must allow it; str+str emits
        // a + b.
        assertEquals("ab", evalString("'a' + 'b'"));
        assertEquals("ab3", evalString("'a' + 'b' + '3'"));
        // The interpolation body of an f-string is a template at the parse layer, so `+` inside it works as usual.
        assertEquals("xab!", evalString("f\"x{'a' + 'b'}!\""));
    }

    @Test
    void mixedStringPlusThrows() throws Exception {
        // 'a' + 5 and 5 + 'a' raise TypeError as in Python; JS + would silently coerce them to 'a5'/'5a'.
        // The error is the TypeError class from the exception prelude, so except TypeError catches it exactly.
        assertEquals("caught", evalString("try:\n    x = 'a' + 5\nexcept TypeError:\n    'caught'"));
        assertEquals("caught", evalString("try:\n    x = 5 + 'a'\nexcept TypeError:\n    'caught'"));
        // Mixed += takes the same path.
        assertEquals("caught", evalString("s = 'a'\ntry:\n    s += 5\nexcept TypeError:\n    'caught'"));
        // Type matching is exact: except ValueError does not match TypeError, so the error is rethrown to the outer handler.
        assertEquals("right", evalString("""
                try:
                    try:
                        x = 'a' + 5
                    except ValueError:
                        x = 'wrong'
                except TypeError:
                    'right'
                """));
    }

    @Test
    void numericAddUnaffected() throws Exception {
        // Plain numeric addition and numeric += keep their semantics.
        assertEquals(3, evalInt("1 + 2"));
        assertEquals(3.5, evalDouble("1.5 + 2"), 0.0);
        assertEquals(7, evalInt("n = 3\nn += 4\nn"));
        // The helper is injected on demand (the needsAdd pre-scan): a module that uses + emits the helper, one that does
        // not use + does not.
        String withAdd = py("1 + 2");
        assertTrue(withAdd.contains("__nekoAdd"), "a module using + needs the add helper: " + withAdd);
        String noAdd = py("2 * 3");
        assertFalse(noAdd.contains("__nekoAdd"), "a module without + must not inject __nekoAdd: " + noAdd);
    }

    @Test
    void bareListSortIsNumericAware() throws Exception {
        // JS default sort is lexicographic ([10,2,1] → [1,10,2]); the bare .sort() call must lower
        // to the same numeric-aware comparator as sorted().
        assertEquals("[1, 2, 10]", evalString("str([10, 2, 1].sort())"));
    }

    @Test
    void multipleBaseClassesAreRejected() {
        // v1 supports single inheritance only; extra bases must be a positioned compile error
        // (previously silently dropped, losing parent B).
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> py("class A:\n    pass\nclass B:\n    pass\nclass C(A, B):\n    pass"));
        assertTrue(ex.getMessage().contains("multiple base"), "must mention multiple base: " + ex.getMessage());
    }

    @Test
    void builtinExceptionRaiseCatchPreservesMessage() throws Exception {
        // raise ValueError('boom') → throw new ValueError("boom"); except ValueError matches the
        // prelude class; e.message carries the text. JS Error stringification is "Name: message",
        // so str(e) is "ValueError: boom" (message preserved; Python would give just "boom").
        String src = """
                try:
                    raise ValueError('boom')
                except ValueError as e:
                    e.message + '|' + str(e)
                """;
        String js = py(src);
        assertTrue(js.contains("throw new ValueError"), "raise ValueError(...) → throw new ValueError: " + js);
        assertTrue(js.indexOf("class Exception extends Error") < js.indexOf("class ValueError extends Exception"),
                "Exception must be declared before ValueError in the prelude: " + js);
        assertEquals("boom|ValueError: boom", evalString(src));
    }

    @Test
    void nativeJsErrorMatchesByTypeName() throws Exception {
        // A JS-native TypeError (null.foo) is not an instance of the prelude classes; the
        // __nekoExcIs .name fallback lets `except TypeError` catch it, and a mismatched type
        // (`except ValueError`) must rethrow it to an outer catch.
        String src = """
                caught = False
                try:
                    None.foo
                except TypeError:
                    caught = True
                caught
                """;
        assertTrue(evalBool(src));
        String rethrown = """
                caught = 'none'
                try:
                    try:
                        None.foo
                    except ValueError:
                        caught = 'wrong'
                except TypeError:
                    caught = 'rethrown'
                caught
                """;
        assertEquals("rethrown", evalString(rethrown));
    }

    @Test
    void membershipInDictAndDictLen() throws Exception {
        // 'a' in d must use hasOwnProperty for dict literals (old code emitted .includes → runtime
        // TypeError on plain objects); len(dict) counts own keys.
        assertTrue(evalBool("'a' in {'a': 1}"));
        assertFalse(evalBool("'z' in {'a': 1}"));
        assertTrue(evalBool("'z' not in {'a': 1}"));
        assertTrue(evalBool("len({}) == 0"));
        assertEquals(2, evalInt("len({'a': 1, 'b': 2})"));
        String js = py("'a' in {'a': 1}");
        assertTrue(js.contains("__nekoIn"), "in must go through __nekoIn: " + js);
    }

    @Test
    void forOverDictIteratesKeys() throws Exception {
        // for k in d must iterate a dict literal's KEYS; a plain JS object is not iterable, so the
        // __nekoIter helper normalizes it to Object.keys (old code threw a runtime TypeError).
        String src = """
                d = {'a': 1, 'b': 2, 'c': 3}
                keys = []
                for k in d:
                    keys.append(k)
                str(keys)
                """;
        String js = py(src);
        assertTrue(js.contains("__nekoIter"), "for over a dict must go through __nekoIter: " + js);
        assertEquals("[a, b, c]", evalString(src));
    }

    @Test
    void emitterErrorIncludesPythonSourceLine() {
        // Emitter-side errors (not parser errors) must carry the offending Python source line so
        // mod authors can locate the failing statement.
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> py("x = 1\ndel x"));
        assertTrue(ex.getMessage().contains("python source line 2"), ex.getMessage());
        ex = assertThrows(IllegalArgumentException.class, () -> py("def f():\n    import os"));
        assertTrue(ex.getMessage().contains("python source line 2"), ex.getMessage());
    }

    @Test
    void printMapsToConsoleLog() throws Exception {
        String js = py("print('hello')");
        assertTrue(js.contains("console.log("), "print() must map to console.log: " + js);
    }

    // ---- exceptions, filtering and method dispatch ----

    @Test
    void raiseBareUserClassIsInstantiated() throws Exception {
        // raise Cls is the same as raise Cls(): a bare user class name is instantiated before it is thrown.
        // Throwing the class object itself never matches the instanceof check in except MyError, so the error escapes.
        String src = """
                class MyError(Exception):
                    pass
                try:
                    raise MyError
                except MyError:
                    'caught'
                """;
        String js = py(src);
        assertTrue(js.contains("throw new MyError();"), "bare raise must instantiate the class: " + js);
        assertEquals("caught", evalString(src));
        // A raise emitted inside a function body before the class definition is instantiated too; the class name is
        // registered during the pre-scan.
        assertEquals("late", evalString("""
                def boom():
                    raise MyError
                class MyError(Exception):
                    pass
                try:
                    boom()
                except MyError:
                    'late'
                """));
    }

    @Test
    void raiseAliasedExceptionClassIsInstantiated() throws Exception {
        // With VE = ValueError, raise VE('boom') becomes throw new VE("boom"); calling the class without new raises
        // a TypeError at runtime. A bare alias raise VE is instantiated as well, the same as raise VE().
        String src = """
                VE = ValueError
                try:
                    raise VE('boom')
                except ValueError as e:
                    e.message
                """;
        String js = py(src);
        assertTrue(js.contains("throw new VE("), "aliased exception call must be a constructor: " + js);
        assertEquals("boom", evalString(src));
        String bare = """
                VE = ValueError
                try:
                    raise VE
                except ValueError:
                    'bare'
                """;
        assertTrue(py(bare).contains("throw new VE();"), "bare aliased raise must instantiate: " + py(bare));
        assertEquals("bare", evalString(bare));
    }

    @Test
    void filterNoneFiltersByTruthiness() throws Exception {
        // filter(None, seq) filters by the Python truthiness of each element.
        // Passing null to .filter would raise a TypeError at runtime because null is not a function.
        // 0 and [] are falsy; 'a', 1 and [2] are truthy.
        String src = """
                kept = list(filter(None, [0, [], 'a', 1, [2]]))
                str(len(kept)) + kept[0] + str(kept[1]) + str(kept[2][0])
                """;
        String js = py(src);
        assertTrue(js.contains("__nekoTruthy"), "filter must use Python truthiness: " + js);
        assertEquals("3a12", evalString(src));
    }

    @Test
    void filterPredicateUsesPythonTruthiness() throws Exception {
        // The predicate return value is judged by Python truthiness too: lambda x: x returns [] (falsy) and [1] (truthy).
        assertEquals(1, evalInt("len(list(filter(lambda x: x, [[], [1]])))"));
        assertEquals(1, evalInt("list(filter(lambda x: x, [[], [1]]))[0][0]"));
        // A plain predicate keeps its original meaning (regression guard).
        assertEquals(2, evalInt("len(list(filter(lambda x: x > 1, [1, 2, 3])))"));
    }

    @Test
    void userClassSortMethodNotHijacked() throws Exception {
        // A user class's own sort must not receive the injected comparator argument; otherwise b.sort() returns the
        // comparator function instead of None.
        String src = """
                class Box:
                    def sort(self, key=None):
                        return key
                b = Box()
                b.sort() is None
                """;
        String js = py(src);
        assertFalse(js.contains("__nekoMethod("), "A known Python instance keeps its own method: " + js);
        assertTrue(evalBool(src));
        // A constructor-call receiver (statically decidable) and a call with arguments pass through directly.
        assertEquals(7, evalInt("class Box:\n    def sort(self, key=None):\n        return key\nBox().sort(7)"));
        assertEquals(3, evalInt("class Box:\n    def sort(self, key=None):\n        return key\nb = Box()\nb.sort(3)"));
    }

    @Test
    void bareListSortStillNumericAware() throws Exception {
        // Regression guard: an array receiver still gets the numeric comparator injected, because JS default sort is
        // lexicographic and would order [10, 2, 1] as [1, 10, 2].
        assertEquals("[1, 2, 10]", evalString("str([10, 2, 1].sort())"));          // Literal receiver.
        String src = """
                xs = [10, 2, 1]
                xs.sort()
                str(xs)
                """;
        assertEquals("[1, 2, 10]", evalString(src));                              // Name receiver, checked at runtime.
    }

    @Test
    void userClassListAndStrMethodsNotHijacked() throws Exception {
        // Both pop() and pop(index) must call the user-defined method, not the list fallback.
        assertEquals("marker", evalString("""
                class Box:
                    def pop(self):
                        return 'marker'
                b = Box()
                b.pop()
                """));
        String indexed = """
                class Box:
                    def pop(self, i):
                        return i * 10
                b = Box()
                b.pop(2)
                """;
        String js = py(indexed);
        assertFalse(js.contains("__nekoMethod("), "A known Python instance keeps its own method: " + js);
        assertEquals(20, evalInt(indexed));
        assertEquals("copied", evalString("class Box:\n    def copy(self):\n        return 'copied'\nb = Box()\nb.copy()"));
        assertEquals(5, evalInt("class Box:\n    def insert(self, i, v):\n        return v\nb = Box()\nb.insert(0, 5)"));
        assertEquals("gone", evalString("class Box:\n    def remove(self, v):\n        return 'gone'\nb = Box()\nb.remove(3)"));
        assertEquals(2, evalInt("class Box:\n    def index(self, v):\n        return 2\nb = Box()\nb.index('x')"));
        assertEquals(3, evalInt("class Box:\n    def count(self, v):\n        return 3\nb = Box()\nb.count('x')"));
        // A constructor-call receiver (statically decidable) passes through directly.
        assertEquals(7, evalInt("class Box:\n    def pop(self, i):\n        return i\nBox().pop(7)"));
    }

    @Test
    void bareListAndStrMethodsStillNativeSemantics() throws Exception {
        // Regression guard: array and string receivers still take their own fallback mapping, the array and non-user
        // branches of the check.
        assertEquals(3, evalInt("""
                xs = [1, 2, 3]
                xs.pop()
                """));
        assertEquals(1, evalInt("""
                xs = [1, 2, 3]
                xs.pop(0)
                """));
        assertEquals("[1, 2]", evalString("""
                xs = [1, 2]
                str(xs.copy())
                """));
        assertEquals("[0, 1, 9]", evalString("""
                xs = [1, 9]
                xs.insert(0, 0)
                str(xs)
                """));
        assertEquals("[1, 3]", evalString("""
                xs = [1, 2, 3]
                xs.remove(2)
                str(xs)
                """));
        assertEquals(1, evalInt("[5, 6, 7].index(6)"));   // A literal receiver is not checked at runtime; it maps directly.
        assertEquals(2, evalInt("""
                s = 'banana'
                s.count('an')
                """));
        assertEquals(2, evalInt("""
                s = 'banana'
                s.index('na')
                """));
    }

    @Test
    void moduloByZeroRaisesZeroDivisionError() throws Exception {
        // Python raises ZeroDivisionError for 7 % 0 where JS silently yields NaN. __nekoMod throws it explicitly, and
        // needsMod must also emit the exception prelude with the ZeroDivisionError class.
        String src = """
                try:
                    x = 7 % 0
                except ZeroDivisionError:
                    'caught'
                """;
        String js = py(src);
        assertTrue(js.contains("integer division or modulo by zero"), js);
        assertTrue(js.contains("class ZeroDivisionError extends ArithmeticError"),
                "needsMod must pull in the exception prelude: " + js);
        assertEquals("caught", evalString(src));
        assertEquals(1, evalInt("(-7) % 2"));   // Regression: modulo by a non-zero value keeps its semantics.
    }

    @Test
    void divisionByZeroRaisesZeroDivisionError() throws Exception {
        // 1/0, 1//0, /=, //= and divmod(1, 0) all raise ZeroDivisionError as in Python, where JS silently yields Infinity.
        assertEquals("div", evalString("try:\n    x = 1 / 0\nexcept ZeroDivisionError:\n    'div'"));
        assertEquals("floordiv", evalString("try:\n    x = 1 // 0\nexcept ZeroDivisionError:\n    'floordiv'"));
        assertEquals("augdiv", evalString("x = 1\ntry:\n    x /= 0\nexcept ZeroDivisionError:\n    'augdiv'"));
        assertEquals("augfloor", evalString("x = 1\ntry:\n    x //= 0\nexcept ZeroDivisionError:\n    'augfloor'"));
        assertEquals("divmod", evalString("try:\n    d = divmod(1, 0)\nexcept ZeroDivisionError:\n    'divmod'"));
        String js = py("1 / 0");
        assertTrue(js.contains("__nekoDiv"), "true division must route through __nekoDiv: " + js);
        js = py("1 // 0");
        assertTrue(js.contains("__nekoFloorDiv"), "floor division must route through __nekoFloorDiv: " + js);
        // Division by a non-zero value keeps its semantics (regression guard).
        assertEquals(4, evalInt("8 / 2"));
        assertEquals(3, evalInt("7 // 2"));
    }

    @Test
    void elifConditionErrorReportsElifLine() {
        // A condition error belongs to the elif header, not the enclosing if.
        String src = """
                x = 1
                if x == 2:
                    y = 1
                elif x @ 2:
                    y = 2
                """;
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> py(src));
        assertTrue(ex.getMessage().contains("python source line 4"),
                "elif condition error must report the elif line: " + ex.getMessage());
        // Errors in the body keep their own line numbers.
        ex = assertThrows(IllegalArgumentException.class, () -> py("x = 1\nif x:\n    pass\nelif x:\n    del x\n"));
        assertTrue(ex.getMessage().contains("python source line 5"),
                "elif body error must report the body line: " + ex.getMessage());
    }

    @Test
    void elifHeaderGetsSourceMapMapping() throws Exception {
        // The generated inline `} else if` line has a source map entry that points back to the Python line of the elif header.
        var result = PythonToJsCompiler.compile(Path.of("test.py"),
                "x = 1\nif x:\n    y = 1\nelif x == 2:\n    y = 2\ny\n", CompileOptions.DEFAULT);
        var obj = JsonParser.parseString(result.sourceMap()).getAsJsonObject();
        String[] jsLines = result.code().split("\n", -1);
        int elseIfLine = -1;
        for (int i = 0; i < jsLines.length; i++) {
            if (jsLines[i].contains("} else if")) { elseIfLine = i; break; }
        }
        assertTrue(elseIfLine >= 0, "emitted JS must contain an inlined else-if: " + result.code());
        var genToOrig = decodeMappings(obj.get("mappings").getAsString());
        assertEquals(3, genToOrig.get(elseIfLine),
                "the else-if JS line must map back to Python line 4 (elif header)");
    }


    @Test
    void syntaxErrorThrowsWithFileContext() {
        assertThrows(IllegalArgumentException.class, () -> py("def f(:\n    pass"));
    }

    @Test
    void sourceMapIsEmittedAndWellFormed() throws Exception {
        var result = PythonToJsCompiler.compile(Path.of("test.py"), "x = 1\n", CompileOptions.DEFAULT);
        assertNotNull(result.sourceMap(), "The Python frontend must emit a source map");
        var obj = JsonParser.parseString(result.sourceMap()).getAsJsonObject();
        assertEquals(3, obj.get("version").getAsInt());
        assertTrue(obj.get("sources").getAsJsonArray().get(0).getAsString().contains("test.py"));
        assertFalse(obj.get("mappings").getAsString().isEmpty(), "mappings must be non-empty");
        assertNotNull(obj.get("sourcesContent"), "sourcesContent (original source) must be present");
    }

    @Test
    void sourceMapMapsStatementsToPythonLines() throws Exception {
        // Two top-level statements on Python lines 1 and 2 → JS lines 0 and 1, mapped back.
        var result = PythonToJsCompiler.compile(Path.of("test.py"), "x = 1\ny = 2\n", CompileOptions.DEFAULT);
        var obj = JsonParser.parseString(result.sourceMap()).getAsJsonObject();
        var genToOrig = decodeMappings(obj.get("mappings").getAsString());
        assertEquals(0, genToOrig.get(0), "JS line 0 ← Python line 1 (origLine 0)");
        assertEquals(1, genToOrig.get(1), "JS line 1 ← Python line 2 (origLine 1)");
    }

    @Test
    void sourceMapMapsFunctionDefToItsLine() throws Exception {
        // def on line 1; the emitted `function f(...) {` (JS line 0) must map back to Python line 1.
        var result = PythonToJsCompiler.compile(Path.of("test.py"), "def f(x):\n    return x\nf(1)\n", CompileOptions.DEFAULT);
        var obj = JsonParser.parseString(result.sourceMap()).getAsJsonObject();
        var genToOrig = decodeMappings(obj.get("mappings").getAsString());
        assertEquals(0, genToOrig.get(0), "the function header line must map to Python line 1");
    }

    @Test
    void sourceMapCoversExpandedWritesAndDistinctStatementsOnOneLine() throws Exception {
        String source = """
                rows = [[1]]
                if True:
                    rows[0] += [2]
                    value = 1; raise ValueError('marker')
                """;
        var result = PythonToJsCompiler.compile(Path.of("test.py"), source, CompileOptions.DEFAULT);
        var maps = new SourceMapRegistry(Path.of("."));
        maps.register("test.py", result.sourceMap());
        int writes = 0;
        int raises = 0;
        String[] generated = result.code().split("\n");
        for (int i = 0; i < generated.length; i++) {
            String line = generated[i];
            var location = maps.getMappedPosition("test.py", i + 1, 1);
            if (line.contains("__neko_py_t")) {
                assertEquals("test.py", location.path, line);
                assertEquals(3, location.line, line);
                assertEquals(5, location.column, line);
                writes++;
            } else if (line.contains("marker")) {
                for (String token : List.of("throw", "ValueError")) {
                    var mapped = maps.getMappedPosition("test.py", i + 1, line.indexOf(token) + 1);
                    assertEquals(4, mapped.line, line);
                    assertEquals(source.lines().toList().get(3).indexOf(token.equals("throw") ? "raise" : token) + 1, mapped.column, line);
                }
                raises++;
            } else if (line.startsWith("const __nekoIter") || line.startsWith("export {")) {
                assertNull(location.path, line);
            }
        }
        assertEquals(3, writes, "The receiver, index and writeback must all map to the assignment");
        assertEquals(1, raises);
    }

    /** Minimal v3 source-map mappings decoder → generated line (0-based) → original line (0-based). */
    private static Map<Integer, Integer> decodeMappings(String mappings) {
        Map<Integer, Integer> out = new HashMap<>();
        String[] lines = mappings.split(";", -1);
        int srcIdx = 0, origLine = 0, origCol = 0;
        for (int genLine = 0; genLine < lines.length; genLine++) {
            String line = lines[genLine];
            int genCol = 0;
            if (!line.isEmpty()) {
                for (String seg : line.split(",")) {
                    int[] vals = decodeVlqSegment(seg);
                    genCol += vals[0];
                    if (vals.length >= 4) {
                        srcIdx += vals[1];
                        origLine += vals[2];
                        origCol += vals[3];
                        out.put(genLine, origLine);
                    }
                }
            }
        }
        return out;
    }

    private static final String BASE64 =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";

    private static int[] decodeVlqSegment(String seg) {
        List<Integer> vals = new ArrayList<>();
        for (int i = 0; i < seg.length(); ) {
            int shift = 0, v = 0, digit;
            do {
                digit = BASE64.indexOf(seg.charAt(i++));
                v |= (digit & 0x1f) << shift;
                shift += 5;
            } while ((digit & 0x20) != 0);
            boolean neg = (v & 1) != 0;
            vals.add(neg ? -(v >>> 1) : (v >>> 1));
        }
        return vals.stream().mapToInt(Integer::intValue).toArray();
    }

    // ---- string methods ----

    @Test
    void strReplaceIsLiteralAndCountAware() throws Exception {
        assertEquals("axb", evalString("'a.b'.replace('.', 'x')"));
        assertEquals("aX.c", evalString("'a[b].c'.replace('[b]', 'X')"));
        assertEquals("Xa", evalString("'$a'.replace('$', 'X')"));
        assertEquals("bb", evalString("'aaaa'.replace('aa', 'b')"));
        assertEquals("baa", evalString("'aaaa'.replace('aa', 'b', 1)"));
        assertEquals("-a-b-c-", evalString("'abc'.replace('', '-')"));
        assertEquals("-a-bc", evalString("'abc'.replace('', '-', 2)"));
    }

    @Test
    void strZfillKeepsSign() throws Exception {
        assertEquals("-0042", evalString("'-42'.zfill(5)"));
        assertEquals("00042", evalString("'42'.zfill(5)"));
        assertEquals("42", evalString("'42'.zfill(2)"));
    }

    @Test
    void strCountHandlesEmptySubstringAndBounds() throws Exception {
        assertEquals(4, evalInt("'abc'.count('')"));
        assertEquals(2, evalInt("'aaaa'.count('aa')"));
        // CPython: 'banana'[3:] == 'ana', so count('na', 3) == 1 (not 2).
        assertEquals(1, evalInt("'banana'.count('na', 3)"));
        assertEquals(2, evalInt("'banana'.count('na')"));
    }

    @Test
    void strSplitHonorsMaxsplit() throws Exception {
        try (var eval = CompilerExecutionAssertions.eval(asScript(py("'a,b,c'.split(',', 1)")))) {
            assertEquals(2, eval.value().getArraySize());
            assertEquals("a", eval.value().getArrayElement(0).asString());
            assertEquals("b,c", eval.value().getArrayElement(1).asString());
        }
        try (var eval = CompilerExecutionAssertions.eval(asScript(py("'a,b,c'.split(',', 0)")))) {
            assertEquals(1, eval.value().getArraySize());
            assertEquals("a,b,c", eval.value().getArrayElement(0).asString());
        }
        try (var eval = CompilerExecutionAssertions.eval(asScript(py("'a,b,c'.split(',')")))) {
            assertEquals(3, eval.value().getArraySize());
            assertEquals("a", eval.value().getArrayElement(0).asString());
            assertEquals("b", eval.value().getArrayElement(1).asString());
            assertEquals("c", eval.value().getArrayElement(2).asString());
        }
    }

    @Test
    void strCountEmptySubstringReversedBounds() throws Exception {
        assertEquals(0, evalInt("'abc'.count('', 2, 1)"));
        assertEquals(0, evalInt("'abc'.count('', 5, 3)"));
        assertEquals(0, evalInt("'abc'.count('', 5, 6)"));
    }

    @Test
    void strMethodsUseCodePoints() throws Exception {
        assertEquals("-😀-", evalString("'😀'.replace('', '-')"));
        assertEquals(2, evalInt("'😀'.count('')"));
        assertEquals("0😀", evalString("'😀'.zfill(2)"));
        assertEquals(4, evalInt("'a😀b'.count('')"));
    }

    @Test
    void userClassReplaceSplitZfillNotHijacked() throws Exception {
        // A statically known user-class receiver (C().m) must call the user method and must not be routed to the
        // fallback mapping at any supported argument count.
        assertEquals("user", evalString("""
                class C:
                    def replace(self, old, rep, count=2):
                        return 'user'
                C().replace('a', 'b', 1)
                """));
        assertEquals("user", evalString("class C:\n    def replace(self, old, rep, count=2):\n        return 'user'\nC().replace('a')"));
        assertEquals("user", evalString("class C:\n    def replace(self, old, rep, count=2):\n        return 'user'\nC().replace('a', 'b')"));
        assertEquals("user", evalString("class C:\n    def split(self, sep, maxsplit=0):\n        return 'user'\nC().split(',', 1)"));
        assertEquals("user", evalString("class C:\n    def zfill(self, width=0):\n        return 'user'\nC().zfill(5)"));
    }

    // ---- JS reserved-word safe renaming ----

    @Test
    void reservedFunctionParamRenamed() throws Exception {
        String js = py("def f(new):\n    return new\nf(7)");
        assertFalse(js.contains("function f(new)"), "reserved param must be renamed: " + js);
        assertTrue(js.contains("__neko$new"), "reserved param must use the safe name: " + js);
        assertEquals(7, evalInt("def f(new):\n    return new\nf(7)"));
    }

    @Test
    void reservedDefaultParamRenamed() throws Exception {
        assertEquals(3, evalInt("def f(new=3):\n    return new\nf()"));
        assertEquals(9, evalInt("def f(new=3):\n    return new\nf(9)"));
    }

    @Test
    void reservedLambdaParamRenamed() throws Exception {
        String js = py("(lambda new: new)(5)");
        assertFalse(js.contains("lambda new"), "reserved lambda param must be renamed: " + js);
        assertEquals(5, evalInt("(lambda new: new)(5)"));
    }

    @Test
    void reservedLocalVarRenamed() throws Exception {
        String js = py("new = 4\nnew");
        assertFalse(js.contains("var new "), "reserved local binding must be renamed: " + js);
        assertEquals(4, evalInt("new = 4\nnew"));
    }

    @Test
    void reservedForTargetRenamed() throws Exception {
        String src = """
                acc = []
                for new in [1, 2, 3]:
                    acc.append(new)
                sum(acc)
                """;
        String js = py(src);
        assertFalse(js.contains("for (var new "), "reserved for target must be renamed: " + js);
        assertEquals(6, evalInt(src));
    }

    @Test
    void reservedClassNameRenamedAndConstructed() throws Exception {
        String src = """
                class new:
                    def __init__(self):
                        self.x = 7
                new().x
                """;
        String js = py(src);
        assertFalse(js.contains("class new "), "reserved class name must be renamed: " + js);
        assertTrue(js.contains("class __neko$new "), js);
        assertEquals(7, evalInt(src));
    }

    @Test
    void reservedExceptBindingRenamed() throws Exception {
        String src = """
                try:
                    raise Exception('boom')
                except Exception as new:
                    new.message
                """;
        String js = py(src);
        assertFalse(js.contains("var new ="), "reserved except binding must be renamed: " + js);
        assertEquals("boom", evalString(src));
    }

    @Test
    void reservedRenameAvoidsUserDefinedCollision() throws Exception {
        String src = """
                new = 40
                __neko$new = 2
                new + __neko$new
                """;
        String js = py(src);
        assertTrue(js.contains("__neko$new_1"), "collision with user-defined __neko$new must be avoided: " + js);
        assertEquals(42, evalInt(src));
    }

    @Test
    void reservedClassFieldIsNotRenamed() throws Exception {
        // Class-body assignments are PROPERTY positions. Reserved-word field names are emitted with
        // a computed property name so the JS stays valid (`["new"] = 5;`); class attributes are
        // instance fields (see classBodyAssignBecomesInstanceField), so access goes through C().
        String src = "class C:\n    new = 5\nC().new";
        String js = py(src);
        assertTrue(js.contains("[\"new\"] = 5;"), "reserved class field must use a computed name: " + js);
        assertFalse(js.contains("static"), "class attribute must not be static: " + js);
        assertEquals(5, evalInt(src));
    }

    @Test
    void reservedClassFieldNamedConstructorUsesComputed() throws Exception {
        String src = "class C:\n    constructor = 5\nC()[\"constructor\"]";
        String js = py(src);
        assertTrue(js.contains("[\"constructor\"] = 5;"), "constructor field must use a computed name: " + js);
        assertFalse(js.contains("static"), "class attribute must not be static: " + js);
        assertEquals(5, evalInt(src));
    }

    @Test
    void reservedClassMethodNameStaysCallable() throws Exception {
        // Method names are property positions too: `new() {}` is legal in a JS class body.
        String src = """
                class C:
                    def new(self):
                        return 7
                C().new()
                """;
        assertEquals(7, evalInt(src));
    }

    @Test
    void reservedClassMethodNamedConstructorUsesComputed() throws Exception {
        // A raw `constructor() {}` method would become the JS constructor, not a normal method.
        // The computed form `["constructor"]() {}` keeps it callable as C().constructor().
        String src = """
                class C:
                    def constructor(self):
                        return 7
                C().constructor()
                """;
        String js = py(src);
        assertTrue(js.contains("[\"constructor\"]()"), "constructor method must use a computed name: " + js);
        assertEquals(7, evalInt(src));
    }

    @Test
    void reservedTupleTargetRenamed() throws Exception {
        String js = py("new, delete = [1, 2]\nnew + delete");
        assertTrue(js.contains("__neko$new"), "tuple target must use the safe name: " + js);
        assertTrue(js.contains("__neko$delete"), "tuple target must use the safe name: " + js);
        assertEquals(3, evalInt("new, delete = [1, 2]\nnew + delete"));
    }

    @Test
    void reservedImportAliasRenamed() throws Exception {
        String ns = py("import math_utils as new");
        assertTrue(ns.contains("import * as __neko$new from './math_utils';"), ns);
        String named = py("from math_utils import pi as new");
        assertTrue(named.contains("import { pi as __neko$new } from './math_utils';"), named);
    }

    @Test
    void reservedWithTargetRenamed() throws Exception {
        String js = py("with 5 as new:\n    pass\nnew");
        assertTrue(js.contains("__neko$new"), "with-as target must use the safe name: " + js);
        assertEquals(5, evalInt("with 5 as new:\n    pass\nnew"));
    }

    @Test
    void reservedWalrusBindingRenamed() throws Exception {
        String js = py("(new := 5) + new");
        assertTrue(js.contains("__neko$new"), "walrus binding must use the safe name: " + js);
        assertEquals(10, evalInt("(new := 5) + new"));
    }

    @Test
    void reservedMatchSequenceStarBindingRenamed() throws Exception {
        String src = """
                def first_rest(xs):
                    match xs:
                        case [first, *new]:
                            return first + sum(new)
                        case _:
                            return 0
                first_rest([1, 2, 3])
                """;
        String js = py(src);
        assertTrue(js.contains("__neko$new"), "match star binding must use the safe name: " + js);
        assertEquals(6, evalInt(src));
    }

    @Test
    void reservedMatchMappingRestBindingRenamed() throws Exception {
        String src = """
                def name_age(d):
                    match d:
                        case {'name': n, **new}:
                            return n + ':' + str(new['age'])
                        case _:
                            return 'none'
                name_age({'name': 'neko', 'age': 3})
                """;
        String js = py(src);
        assertTrue(js.contains("__neko$new"), "match rest binding must use the safe name: " + js);
        assertEquals("neko:3", evalString(src));
    }

    @Test
    void reservedStarArgsParamRenamed() throws Exception {
        String js = py("def first(*new):\n    return new[0]\nfirst(7, 8)");
        assertTrue(js.contains("...__neko$new"), "star-args param must use the safe name: " + js);
        assertEquals(7, evalInt("def first(*new):\n    return new[0]\nfirst(7, 8)"));
    }

    @Test
    void reservedKwargsParamRenamed() throws Exception {
        String js = py("def get_x(**new):\n    return new['x']\nget_x(x=5)");
        assertTrue(js.contains("var __neko$new = {};"), "kwargs param must use the safe name: " + js);
        assertEquals(5, evalInt("def get_x(**new):\n    return new['x']\nget_x(x=5)"));
    }

    // ---- formatting, attribute access and nested calls ----

    @Test
    void percentFormattingOnStrings() throws Exception {
        // "%s=%d" % (k, v) formats the string; a numeric modulo would silently produce NaN.
        assertEquals("a=1", evalString("'a=%d' % 1"));
        assertEquals("x and y", evalString("'%s and %s' % ('x', 'y')"));
        assertEquals("3.14", evalString("'%.2f' % 3.14159"));
        assertEquals("100%", evalString("'100%%' % ()"));
        assertEquals("  42", evalString("'%4d' % 42"));
        assertEquals("ff", evalString("'%x' % 255"));
        // Numeric modulo is unaffected.
        assertEquals(1, evalInt("-7 % 2"));
    }

    @Test
    void stringJoinIsPythonOrder() throws Exception {
        // sep.join(iterable): the receiver is the separator and the argument is the iterable, so it must not be emitted
        // as a plain JS sep.join(...) call.
        assertEquals("a,b,c", evalString("','.join(['a', 'b', 'c'])"));
        assertEquals("abc", evalString("''.join(['a', 'b', 'c'])"));
    }

    @Test
    void classAttributeReadableThroughSelf() throws Exception {
        // Class attributes are read and written through self, so self.total += 1 uses instance semantics. Compiling
        // them as static fields would make access through self return NaN.
        assertEquals(1, evalInt("""
                class Counter:
                    total = 0
                    def bump(self):
                        self.total = self.total + 1
                        return self.total
                Counter().bump()
                """));
        assertEquals(5, evalInt("class C:\n    x = 5\nC().x"));
    }

    @Test
    void dictGetMissingKeyIsNoneForIsCheck() throws Exception {
        // d.get(k) returns None for a missing key, so is None holds. Compiling it as a bare index would yield
        // undefined and break is None.
        assertEquals("True", evalString("d = {'a': 1}\nstr(d.get('missing') is None)"));
        assertEquals("False", evalString("d = {'a': 1}\nstr(d.get('a') is None)"));
        assertEquals("fallback", evalString("d = {}\nstr(d.get('k', 'fallback'))"));
    }

    @Test
    void dictionaryGetEvaluatesReceiverKeyAndDefaultOnceInOrder() throws Exception {
        String lookup = """
                d = {'a': 1, 'b': 2}
                keys = ['b', '%s']
                backup = [0]
                result = 0 < d.get(keys.pop(), backup.pop()) < 2
                str([result, len(keys), len(backup)])
                """;
        assertEquals("[True, 1, 0]", evalString(lookup.formatted("a")));
        assertEquals("[False, 1, 0]", evalString(lookup.formatted("z")));
        assertEquals("[None, [1, 2, 3]]", evalString("""
                calls = []
                def mark(number, value):
                    calls.append(number)
                    return value
                rows = [{'a': None}]
                result = rows[mark(1, 0)].get(mark(2, 'a'), mark(3, 7))
                str([result, calls])
                """));
        assertEquals(9, evalInt("{'a': 1}.get('toString', 9)"));
        assertEquals(42, evalInt("""
                class Lookup:
                    def __init__(self):
                        self.base = 40
                    def get(self, key):
                        return self.base + key
                lookup = Lookup()
                lookup.get(2)
                """));
    }

    @Test
    void strUsesPythonSpellings() throws Exception {
        // str() and print() use Python spellings: None/True/False, with array elements formatted recursively.
        // JS spellings would be wrong.
        assertEquals("None", evalString("str(None)"));
        assertEquals("True", evalString("str(True)"));
        assertEquals("[1, None, True]", evalString("str([1, None, True])"));
        assertEquals("{'a': 1}", evalString("str({'a': 1})"));
    }

    @Test
    void nestedDefInsideMethodKeepsSelf() throws Exception {
        // A def nested in a method refers to the outer self through the closure. Emitting it as a function would
        // rebind this and leave self undefined.
        assertEquals(20, evalInt("""
                class C:
                    def __init__(self):
                        self.n = 10
                    def outer(self):
                        def inner():
                            return self.n * 2
                        return inner()
                C().outer()
                """));
    }

    @Test
    void deeplyNestedMethodAndFunctionCallsCompileInLinearTime() throws Exception {
        // 26 nested levels would require >67M emitExpr calls under the old O(2^d) duplicate emission.
        int depth = 26;
        StringBuilder nestedReplace = new StringBuilder("\"a\"");
        for (int i = 0; i < depth; i++) {
            nestedReplace.insert(0, "x.replace(").append(", \"b\")");
        }
        String replaceSrc = "x = \"a\"\n" + nestedReplace;
        String replaceJs = assertTimeoutPreemptively(Duration.ofSeconds(2), () -> py(replaceSrc));
        assertTrue(replaceJs.contains("__nekoPyStrReplace"), "nested replace should emit the str replace helper");
        assertEquals("a", evalString(replaceSrc));

        StringBuilder nestedUnmapped = new StringBuilder("\"ok\"");
        for (int i = 0; i < depth; i++) {
            nestedUnmapped.insert(0, "x.wrap(").append(")");
        }
        String unmappedSrc = "class Box:\n    def wrap(self, v):\n        return v\nx = Box()\n" + nestedUnmapped;
        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> py(unmappedSrc));
        assertEquals("ok", evalString(unmappedSrc));

        StringBuilder nestedFn = new StringBuilder("42");
        for (int i = 0; i < depth; i++) {
            nestedFn.insert(0, "ident(").append(")");
        }
        String fnSrc = "def ident(v):\n    return v\n" + nestedFn;
        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> py(fnSrc));
        assertEquals(42, evalInt(fnSrc));
    }

    @Test
    void fStringInterpolationErrorRepositionsLineAndColumn() {
        // Line 3: `s = f"hello {1 +}"` -> f-string content starts at col 7, `{` is at col 13,
        // `1 +` starts at offset 7 (col 14), and EOF after `+` is at relative col 4 -> authored col 17.
        String parseSrc = "x = 1\ny = 2\ns = f\"hello {1 +}\"\n";
        IllegalArgumentException parseErr = assertThrows(IllegalArgumentException.class, () -> py(parseSrc));
        assertInstanceOf(NekoCompileException.class, parseErr.getCause(),
                "f-string parse error must preserve NekoCompileException cause: " + parseErr);
        NekoCompileException parseCause = (NekoCompileException) parseErr.getCause();
        assertEquals(3, parseCause.line(), "f-string parse error line: " + parseCause.getMessage());
        assertEquals(17, parseCause.column(), "f-string parse error col: " + parseCause.getMessage());
        assertTrue(parseCause.getMessage().startsWith("python parse error at line 3, col 17 (in f-string interpolation): "),
                "f-string parse error message format must stay exact: " + parseCause.getMessage());

        // Lex error inside an f-string interpolation (unexpected '?' at col 16 on line 2).
        String lexSrc = "x = 1\ns = f\"val {1 + ?}\"\n";
        IllegalArgumentException lexErr = assertThrows(IllegalArgumentException.class, () -> py(lexSrc));
        assertInstanceOf(NekoCompileException.class, lexErr.getCause(),
                "f-string lex error must preserve NekoCompileException cause: " + lexErr);
        NekoCompileException lexCause = (NekoCompileException) lexErr.getCause();
        assertEquals(2, lexCause.line(), "f-string lex error line: " + lexCause.getMessage());
        assertEquals(16, lexCause.column(), "f-string lex error col: " + lexCause.getMessage());
        assertEquals("python parse error at line 2, col 16 (in f-string interpolation): unexpected character '?'",
                lexCause.getMessage(),
                "f-string lex error message format must stay exact");
    }
}
