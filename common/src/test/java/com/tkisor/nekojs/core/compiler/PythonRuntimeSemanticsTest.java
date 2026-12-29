package com.tkisor.nekojs.core.compiler;

import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.api.compiler.NekoCompileException;
import com.tkisor.nekojs.core.compiler.python.PythonToJsCompiler;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static com.tkisor.nekojs.core.compiler.CompilerSemanticsTest.python;
import static org.junit.jupiter.api.Assertions.*;

class PythonRuntimeSemanticsTest {
    @Test void indexAndSliceShareTheCodePointModel() throws Exception {
        python("""
                x = '🍊x🌳'
                first = -3
                last = -1
                xs = [1, 2, 3]
                xs[last] += 8
                del xs[first]
                result = [x[first], x[last], x[1], x[::-1], ''.join(reversed(x)), xs]
                try:
                    x[-4]
                except IndexError:
                    result.append('caught')
                """, "[\"🍊\",\"🌳\",\"x\",\"🌳x🍊\",\"🌳x🍊\",[2,11],\"caught\"]");
    }

    @Test void dictionaryAndSetMergeRespectIdentityAndNeverTruncateToInt32() throws Exception {
        python("""
                left = {'constructor': 'left', 'a': 1}
                left['__proto__'] = [1]
                left['__proto__'] += [2]
                alias = left
                right = {'constructor': 'right', 'b': 2}
                merged = left | right
                before = left['constructor']
                left |= right
                a = {1, 2}
                b = a
                c = a | {2, 3}
                a |= {4}
                result = [merged['__proto__'], before, alias['constructor'], left is alias, merged is left,
                          merged == left, 3 in c, 4 in b, 3 in a, 4 in c, 4294967296 | 3]
                try:
                    invalid = {} | 3
                except TypeError:
                    result.append('bad')
                """, "[[1,2],\"left\",\"right\",true,false,true,true,true,false,false,4294967299,\"bad\"]");
    }

    @Test void equalityAndMembershipUseContentsAndIdentityStaysSeparate() throws Exception {
        python("""
                x = {'a': [1, 2], 'b': [3]}
                y = {'b': [3], 'a': [1, 2]}
                items = [0, x, x]
                result = [x == y, x != y, x is y, x is not y, y in items, items.index(y), items.count(y)]
                items.remove(y)
                result.append(len(items))
                left = []
                right = []
                left.append(left)
                right.append(right)
                try:
                    left == right
                except RecursionError:
                    result.append('recursive')
                """, "[true,false,false,true,true,1,2,2,\"recursive\"]");
    }

    @Test void builtinsAndClassesCanBeShadowedWithoutLeakingAcrossScopes() throws Exception {
        python("""
                def echo(x):
                    return x
                class C:
                    pass
                def choose(C, len):
                    return C(len(3))
                def fn(Object, String, Set, Array, __nekoLen):
                    return len('🍊') + __nekoLen(8)
                sizes = [len(5) for len in [echo]]
                mapped = {len(4): len(9) for len in [echo]}
                result = [choose(echo, echo), sizes, mapped, len(sizes), fn(0, 0, 0, 0, echo)]
                """, "[3,[5],{\"4\":9},1,9]");
    }

    @Test void consumingOneItemKeepsTheRestAvailable() throws Exception {
        python("""
                events = []
                def values():
                    for n in range(5):
                        events.append(n)
                        yield n
                seq = map(lambda n: n + 1, values())
                result = [len(events), any(seq), len(events), next(seq), len(events)]
                seq2 = filter(lambda n: n > 1, values())
                result.append(next(seq2))
                result.append(list(zip([1], seq2)))
                result.append(next(seq2))
                result.append(next(seq2, 'done'))
                result.append(list(enumerate('🍊x', 3)))
                d = {'a': 1, 'b': 2}
                result.append([list(d), next(iter(d))])
                try:
                    next(seq2)
                except StopIteration:
                    result.append('stopped')
                """, "[0,true,1,2,2,2,[[1,3]],4,\"done\",[[3,\"🍊\"],[4,\"x\"]],[[\"a\",\"b\"],\"a\"],\"stopped\"]");
    }

    @Test void builtinArgumentsAreEvaluatedOnceAndKeysAreStable() throws Exception {
        python("""
                events = []
                def mark(n):
                    events.append(n)
                    return n
                class Item:
                    value = 1
                def key(item):
                    events.append(item)
                    return len(item)
                records = ['aa','bb','c']
                result = [hex(mark(8)), round(2.5), round(-1.5), round(1.24, mark(1)),
                          getattr(Item(), mark('value'), mark(7)),
                          sorted(records, key=key, reverse=True), min(records, key=key), events]
                """, "[\"0x8\",2,-2,1.2,1,[\"aa\",\"bb\",\"c\"],\"c\",[8,1,\"value\",7,\"aa\",\"bb\",\"c\",\"aa\",\"bb\",\"c\"]]");
    }

    @Test void rejectedEditorAliasesAndDuplicateParametersHaveSourceCoordinates() {
        for (String statement : new String[]{"from nekojs import Item as I", "def f(a, a):\n    pass"}) {
            var failure = assertThrows(IllegalArgumentException.class, () ->
                    PythonToJsCompiler.compile(Path.of("error.py"), "\n" + statement + "\n", CompileOptions.DEFAULT).code());
            var diagnostic = assertInstanceOf(NekoCompileException.class, failure.getCause());
            assertEquals(2, diagnostic.line(), failure.getMessage());
        }
    }

    @Test void keywordBindingUsesSourceOrderAndDistinguishesMissingFromNone() throws Exception {
        python("""
                seen = []
                def mark(n):
                    seen.append(n)
                    return n
                def take(x=5, **kw):
                    return [x, kw]
                result = [take(a=mark(1), **{'b':mark(2)}, c=mark(3)), seen, take(None), take(__nekoKw=1)]
                try:
                    take(1, x=2)
                except TypeError:
                    result.append("duplicate")
                try:
                    take(a=2, **{'a': 3})
                except TypeError:
                    result.append("spread")
                """, "[[5,{\"a\":1,\"b\":2,\"c\":3}],[1,2,3],[null,{}],[5,{\"__nekoKw\":1}],\"duplicate\",\"spread\"]");
        for (String call : new String[]{"take(x=1, x=2)", "take(y=2, 3)", "len(x=3)", "sorted([], order=3)"}) {
            assertThrows(IllegalArgumentException.class, () ->
                    PythonToJsCompiler.compile(Path.of("invalid.py"), "def take(**kwargs): pass\n" + call, CompileOptions.DEFAULT).code());
        }
    }

    @Test void hostileDepthGetsSourceDiagnosticsBeforeTheVmStackIsExhausted() {
        for (String source : java.util.List.of("(".repeat(4096) + "0" + ")".repeat(4096),
                "1 + ".repeat(4096) + "1", "not ".repeat(4096) + "True", "x" + ".field".repeat(4096))) {
            var error = assertThrows(IllegalArgumentException.class, () ->
                    PythonToJsCompiler.compile(Path.of("deep.py"), source, CompileOptions.DEFAULT).code());
            assertTrue(error.getMessage().contains("nesting limit"), error.getMessage());
        }
    }

    @Test void yieldInsideShortCircuitAndComparisonUsesTheOriginalGenerator() throws Exception {
        python("""
                def values():
                    x = (yield 1) or (yield 2)
                    y = (yield 3) and (yield 4)
                    z = 0 < (yield 5) < (yield 6)
                    yield [x, y, z]
                g = values()
                result = [g.next().value, g.next(0).value, g.next(8).value,
                          g.next([]).value, g.next(2).value, g.next(4).value]
                """, "[1,2,3,5,6,[8,[],true]]");
    }

    @Test void namedExpressionsDeclareTheirOwnScopeAndCaptureOnce() throws Exception {
        python("""
                if (n := 7):
                    a = n
                def local():
                    if (n := 9):
                        return n
                values = [(k := x + 1) for x in [1,2]]
                result = [a, local(), n, values, k]
                """, "[7,9,7,[2,3],3]");
    }

    @Test void failedMatchCandidatesArePrivateAndGettersAreReadOnlyOnce() throws Exception {
        python("""
                result = []
                class Point:
                    @property
                    def axes(self):
                        result.append('read')
                        return [1, 2]
                x = 17
                def subject():
                    result.append('subject')
                    return Point()
                match subject():
                    case Point(axes=[1,x]) if x == 9:
                        result.append('unreachable')
                    case Point(missing=x):
                        result.append('missing')
                    case _:
                        result.append(x)
                match None:
                    case {'x': x}: result.append('bad')
                    case _: result.append('skipped')
                match {'a':2,'__proto__':3}:
                    case {'a':x, **rest} if x == 2:
                        result.append(rest['__proto__'])
                match [1, 7]:
                    case [0, n] | [1, n]: result.append(n)
                result.append(x)
                """, "[\"subject\",\"read\",17,\"skipped\",3,7,2]");
    }

    @Test void decoratorsAreReadTopDownBeforeDefaultsThenAppliedBottomUp() throws Exception {
        python("""
                result = []
                def make(name):
                    result.append(name)
                    def apply(value):
                        result.append(name + '!')
                        return value
                    return apply
                class Registry:
                    @property
                    def first(self): return make('a')
                    @property
                    def second(self): return make('b')
                registry = Registry()
                @registry.first
                @registry.second
                def f(x=result.append('default')): pass
                @registry.second
                class K: pass
                """, "[\"a\",\"b\",\"default\",\"b!\",\"a!\",\"b\",\"b!\"]");
    }

    @Test void receiversAreLexicalAndLocalArgumentsMayShadowThem() throws Exception {
        python("""
                class Box:
                    def __init__(instance, value):
                        instance.value = value
                    def values(self):
                        def gen():
                            yield self.value
                        def local(self):
                            return self + 1
                        def outer(**kw):
                            return kw['x'] + self.value
                        return [list(gen()), local(3), outer(x=5), [self * 2 for self in [2,3]], self.value]
                    @classmethod
                    def name(kind): return kind.nameTag
                Box.nameTag = 'box'
                result = [Box(8).values(), Box.name()]
                """, "[[[8],4,13,[4,6],8],\"box\"]");
    }

    @Test void iteratorMembershipIsLazyAndDoesNotCloseTheGenerator() throws Exception {
        python("""
                seen = []
                def stream():
                    for i in range(4):
                        seen.append(i)
                        yield [i]
                it = stream()
                result = [[1] in it, list(seen), next(it), [0] not in it, seen]
                """, "[true,[0,1],[2],true,[0,1,2,3]]");
    }

    @Test void nestedFunctionCannotBreakItsParentsLoopOrReraiseItsException() {
        for (String source : new String[]{
                "for i in [1]:\n    def invalid(): break",
                "while True:\n    def invalid(): continue",
                "try: pass\nexcept:\n    def invalid(): raise",
                "yield 3", "return 1",
                "match [1,1]:\n    case [x,x]: pass",
                "match [1,2]:\n    case [1,x] | [2,y]: pass"}) {
            var error = assertThrows(IllegalArgumentException.class, () ->
                    PythonToJsCompiler.compile(Path.of("case.py"), source, CompileOptions.DEFAULT).code(), source);
            var diagnostic = assertInstanceOf(NekoCompileException.class, error.getCause());
            assertEquals((int) source.lines().count(), diagnostic.line(), source);
            assertTrue(diagnostic.column() > 0, source);
        }
    }

    @Test void keywordsUseTheActualLocalSignatureAndNeverAnUnrelatedHostMethod() throws Exception {
        python("""
                seen = []
                def mark(n):
                    seen.append(n)
                    return n
                def f(a, b=10): return [a, b]
                class C:
                    def __init__(self, x): self.x = x
                    def value(self, k=0): return self.x + k
                    def apply(self): return self.value(k=1)
                c = C(x=2)
                result = [f(b=mark(1), a=mark(2)), seen, c.value(k=6), c.apply(), f(**{'a': 3})]
                try:
                    f(**{'something': 1, 'a': 2})
                except TypeError: result.append('unknown')
                """, "[[2,1],[1,2],8,3,[3,10],\"unknown\"]");
        var error = assertThrows(IllegalArgumentException.class, () -> PythonToJsCompiler.compile(Path.of("host.py"), """
                import host
                class C:
                    def call(self, **kw): return kw
                host.call(x=2)
                """, CompileOptions.DEFAULT).code());
        assertTrue(error.getMessage().contains("local Python"), error.getMessage());
    }

    @Test void largeRangesStayLazyAndLoopsLeaveGeneratorsResumable() throws Exception {
        python("""
                large = range(1000000000, 0, -2)
                result = [len(large), large[0], large[-1], large[1:4], bool(range(0))]
                def values():
                    yield 1
                    yield 2
                it = values()
                for n in it:
                    break
                result.append(next(it))
                try:
                    for x, y in [[1,2], [3]]:
                        result.append(x+y)
                except ValueError:
                    result.append('short')
                """, "[500000000,1000000000,2,[999999998,999999996,999999994],false,2,3,\"short\"]");
    }

    @Test void withUnwindsOnlyEnteredManagersAndMethodsRespectEvaluationOrder() throws Exception {
        python("""
                result = []
                class Manager:
                    def __init__(self, name): self.name = name
                    def __enter__(self):
                        result.append('enter ' + self.name)
                        if self.name == 'b': raise ValueError('b')
                        return self
                    def __exit__(self):
                        result.append('exit ' + self.name)
                try:
                    with Manager('a'), Manager('b'): pass
                except ValueError: result.append('caught')
                def obj():
                    result.append('receiver')
                    return result
                def arg():
                    result.append('arg')
                    return 'value'
                obj().append(arg())
                data = {'k': 1}
                data.update({'__proto__': 2})
                result.append(data.pop('k'))
                result.append(data.copy()['__proto__'])
                result.append('🍊x'.find('x'))
                """, "[\"enter a\",\"enter b\",\"exit a\",\"caught\",\"receiver\",\"arg\",\"value\",1,2,1]");
    }

    @Test void setOperationsRetainAliasesAndIntegerOperatorsKeepWideBits() throws Exception {
        python("""
                a = {1,2,3}
                b = {2,3,4}
                old = a
                result = [sorted(a & b), sorted(a - b), sorted(a ^ b)]
                a &= b
                a ^= {3,4}
                a -= {2}
                a.update([5,6])
                result.append(sorted(old))
                wide = 1 << 40
                result.append([wide >> 39, (wide | 3) & wide, (wide ^ 4), ~wide, True & False])
                xs = [1,2]
                alias = xs
                xs *= 3
                result.append(alias)
                try: 2 // False
                except ZeroDivisionError: result.append('zero')
                try: 1 << 90
                except OverflowError: result.append('overflow')
                """, "[[2,3],[1],[1,4],[4,5,6],[2,1099511627776,1099511627780,-1099511627777,false],[1,2,1,2,1,2],\"zero\",\"overflow\"]");
    }

    @Test void integerConversionConsumesTheEntireLiteralAndRespectsTheSafeRange() throws Exception {
        python("""
                result = [int(), int(-1.9), int(True), int('  -0xFF ', 0), int('1_001', 2)]
                for text in ['bad','9abc','1.5','1__2','']:
                    try: result.append(int(text))
                    except ValueError: result.append('bad')
                try: int('9007199254740992')
                except OverflowError: result.append('limit')
                """, "[0,-1,1,-255,9,\"bad\",\"bad\",\"bad\",\"bad\",\"bad\",\"limit\"]");
    }

    @Test void starredTargetsUnpackInStatementsLoopsAndComprehensions() throws Exception {
        python("""
                a, *b, c = 'x🍊z'
                (*prefix, end) = range(4)
                result = [a, b, c, prefix, end, [[x, rest] for x, *rest in [[1], [2, 3, 4]]]]
                for x, *y, z in [(1,2,3), (4,5)]: result.append([x,y,z])
                try: a, *b, c = [1]
                except ValueError: result.append('short')
                try: [x+y for x,y in [(1,2,3)]]
                except ValueError: result.append('long')
                """, """
                ["x",["🍊"],"z",[0,1,2],3,[[1,[]],[2,[3,4]]],[1,[2],3],[4,[],5],"short","long"]""");
        var failure = assertThrows(IllegalArgumentException.class, () ->
                PythonToJsCompiler.compile(Path.of("pair.py"), "x, *a, *b = [1,2,3]", CompileOptions.DEFAULT).code());
        var error = assertInstanceOf(NekoCompileException.class, failure.getCause());
        assertEquals(1, error.line());
        assertTrue(error.getMessage().contains("multiple starred targets"), error.getMessage());
    }

    @Test void pythonCallbacksRetainTheCorrectReceiverAndBuiltinBinding() throws Exception {
        python("""
                class Box:
                    def __init__(self, n): self.n = n
                    @classmethod
                    def create(cls, value): return cls(value)
                    def read(self): return self.n
                    @property
                    def double(self): return 2*self.n
                class Child(Box):
                    def __init__(self, value): super().__init__(value + 1)
                obj = Child.create(4)
                read = Child(8).read
                factory = Child.create
                strings = ['xy','z','abc','mn']
                result = [obj.double, isinstance(obj, Child), read(), factory(2).read(),
                          sorted(strings, key=len, reverse=True), min(strings, key=len), list(map(int, ['3','7']))]
                """, """
                [10,true,9,3,["abc","xy","mn","z"],"z",[3,7]]""");
    }

    @Test void formattingUsesPythonTruthValuesAndUnicodeWidths() throws Exception {
        python("""
                a, v, w = True, None, [1, False]
                result = [f"{a}/{v}/{w}", f"{a!s}:{v!r}", f"{'🍊':>3}", f"{-2:05d}", f"{'x':4}",
                          f"{'🍊orange':.1s}", f"{-13:+#06x}", format(0.5, ".1e"), f"{23:4}"]
                try: format(1, '999999999')
                except ValueError: result.append('limit')
                """, """
                ["True/None/[1, False]","True:None","  🍊","-0002","x   ","🍊","-0x00d","5.0e-01","  23","limit"]""");
    }

    @Test void contextHooksAreReadOnlyOnceAndRetainTheirReceiver() throws Exception {
        var code = PythonToJsCompiler.compile(Path.of("input.py"), """
                def consume(Reflect):
                    with manager as value:
                        record(value)
                consume(None)
                """, CompileOptions.DEFAULT).code();
        CompilerSemanticsTest.check("""
                const result = [];
                const record = value => result.push(value);
                const manager = {
                    tag: 4,
                    get __enter__() {
                        record('get enter');
                        return function () {
                            record('enter');
                            delete this.__exit__;
                            return this.tag;
                        };
                    },
                    get __exit__() {
                        record('get exit');
                        return function () { record('exit ' + this.tag); };
                    }
                };
                """ + code.replaceFirst("\\nexport \\{[^}]*};\\s*$", ""),
                "[\"get enter\",\"get exit\",\"enter\",4,\"exit 4\"]");
    }

    @Test void aLongListOfManagersConsumesTheNestingBudget() {
        var error = assertThrows(IllegalArgumentException.class,
                () -> PythonToJsCompiler.compile(Path.of("input.py"), "with " + "a, ".repeat(5000) + "b: pass\n", CompileOptions.DEFAULT).code());
        assertTrue(error.getMessage().contains("nesting limit"), error.getMessage());
    }
}
