package com.tkisor.nekojs.core.compiler;

import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.core.compiler.python.PythonToJsCompiler;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static com.tkisor.nekojs.core.compiler.CompilerSemanticsTest.python;
import static org.junit.jupiter.api.Assertions.*;

/// Observable Python behavior across parsing, binding, lowering and Graal execution.
class PythonConformanceTest {
    @Test
    void contextualKeywordsAnnotationsAndFormattedStrings() throws Exception {
        python("""
                match = lambda n: n + 1
                case: int = match(3)
                class Box:
                    def __init__(self): self.value: int = case
                d = {':': 'oak'}
                label = 'a:' f"{f"{d[":"]}"}" '!'
                def values():
                    text = f"got {(yield 1)}"
                    yield text
                result = [Box().value, label, list(values())]
                """, "[4,\"a:oak!\",[1,\"got None\"]]");
    }

    @Test
    void invalidBindingsAndIncompleteSuitesFailDuringCompilation() {
        for (String source : new String[]{
                "try: pass", "try: pass\nelse: pass", "def run(class): pass",
                "def bad():\n    print(x)\n    global x",
                "def outer(x):\n    def bad():\n        print(x)\n        nonlocal x",
                "x := 0", "[x := x for x in xs]", "{**d, *x for x in rows}",
                "match value:\n    case _: pass\n    case 1: pass",
                "match value:\n    case +1: pass", "match value:\n    case {1:a, True:b}: pass",
                "def g(): return [yield x for x in xs]", "name$1 = 2",
                "if True:\n\tpass\n        pass"
        }) {
            assertThrows(IllegalArgumentException.class, () -> PythonToJsCompiler.compile(
                    Path.of("invalid.py"), source, CompileOptions.DEFAULT), source);
        }
    }

    @Test
    void capturesUseLiteralKeysBuiltinTypesAndCommittedGuardBindings() throws Exception {
        python("""
                result = []
                match {True: 2, None: 'ok', 4: 'tail'}:
                    case {1: int(n), None: str(tag), **rest} if (n := n + 1):
                        result.append([n, tag, rest[4]])
                match range(4):
                    case [first, *middle, last] if False: pass
                result.append([first, middle, last])
                class Missing:
                    @property
                    def state(self): raise AttributeError('missing')
                match Missing():
                    case Missing(state='ready'): result.append('bad')
                    case _: result.append('absent')
                """, "[[3,\"ok\",\"tail\"],[0,[1,2],3],\"absent\"]");
    }

    @Test
    void defaultsExecuteInTheDefiningScopeAndDefinitionsTakeEffectInOrder() throws Exception {
        python("""
                def run():
                    def action(value=(len := lambda x: 17)): return value([])
                    first = action()
                    def action(): return 2
                    return [first, action(), len([])]
                def f(): return 10
                result = [run(), f()]
                if True:
                    def f(): return 20
                result.append(f())
                class C:
                    if True:
                        ready = 42
                result.append(C.ready)
                """, "[[17,2,17],10,20,42]");
    }

    @Test
    void dictionaryAndKeywordSpreadsSnapshotAtThePointOfEvaluation() throws Exception {
        python("""
                result = []
                src = {'2': 2, '1': 1}
                def change():
                    src['2'] += 10
                    return True
                def f(**kw): return [list(kw), kw['2']]
                result.append(f(**src, later=change()))
                result.append({**src, 'later': change()}['2'])
                result.append([*src])
                try: f(**src, **src, late=change())
                except TypeError: result.append(src['2'])
                try: f(**[('x', 1)])
                except TypeError: result.append('keywords')
                try: bad = {**[('x', 1)]}
                except TypeError: result.append('mapping')
                """, "[[[\"2\",\"1\",\"later\"],2],12,[\"2\",\"1\"],22,\"keywords\",\"mapping\"]");
    }

    @Test
    void flatDictionaryAndSharedExpressionGraphsScaleWithTheSource() throws Exception {
        String entries = IntStream.range(0, 2048).mapToObj(i -> i + ":" + i)
                .collect(Collectors.joining(","));
        var source = new StringBuilder("values = {").append(entries).append("}\nv0 = 0.0\n");
        for (int i = 1; i <= 80; ++i) {
            source.append("v").append(i).append(" = v").append(i - 1).append(" + v").append(i - 1).append('\n');
        }
        python(source + "result = [len(values), values[2047], str(v80)]", "[2048,2047,\"0.0\"]");
    }

    @Test
    void positionalPatternsUseTheDeclaredAttributeOrder() throws Exception {
        python("""
                class Step:
                    __match_args__ = ('end', 'start')
                    start = 3
                    end = 9
                match Step():
                    case Step(a, b): result = [a, b]
                try:
                    match Step():
                        case Step(x, end=y): pass
                except TypeError: result.append('duplicate')
                """, "[9,3,\"duplicate\"]");
    }

    @Test
    void methodReferencesRetainTheirReceiverAndCallsUseTheChosenOverride() throws Exception {
        python("""
                class Base:
                    def call(self): return self.adjust(amount=7, extra=4)
                    def adjust(self, amount, extra): return -1
                    def count(self): return 9
                    @classmethod
                    def create(cls): return cls()
                    @staticmethod
                    def scale(x): return x * 2
                class Leaf(Base):
                    def adjust(self, extra, amount): return amount - extra
                def make(cls): return cls()
                def invoke(obj): return obj.count()
                a = make(Leaf)
                b = a.create()
                callback = a.call
                result = [callback(), callback == a.call, callback == b.call,
                          invoke(b), a.scale(4), Base.count(b), isinstance(b, Leaf)]
                """, "[3,true,false,9,8,9,true]");
    }

    @Test
    void overridesDoNotImplicitlyCallBaseInitializersOrRebindReceivers() throws Exception {
        python("""
                class Parent:
                    def __init__(self, x): raise ValueError('unexpected')
                    def __str__(self): return 'base'
                class Child(Parent):
                    def __init__(self): self.n = 1
                    def __str__(self): return super().__str__() + '!'
                    def assign(self, other):
                        self = other
                        self.n = 3
                x = Child()
                y = Child()
                x.assign(y)
                result = [x.n, y.n, str(x)]
                """, "[1,3,\"base!\"]");
    }

    @Test
    void methodDecoratorsAndRedefinedSignaturesReceiveTheActualArguments() throws Exception {
        python("""
                class Wrapper:
                    def __init__(self): self.factor = 4
                    def decorate(self, f): return lambda x: self.factor * f(x)
                    def send(self, old): return 0
                    def send(self, new): return new
                    @classmethod
                    def make(cls, **kwargs): return cls()
                obj = Wrapper()
                @obj.decorate
                def inc(x): return x + 1
                result = [inc(2), obj.send(new=8)]
                try: obj.send(old=1)
                except TypeError: result.append('old')
                try: Wrapper.make(**{'cls': 7})
                except TypeError: result.append('duplicate')
                """, "[12,8,\"old\",\"duplicate\"]");
    }

    @Test
    void dynamicExceptionTypesAndBareRaisesFollowTheActiveHandler() throws Exception {
        python("""
                result = []
                def throw(cls): raise cls
                def again(): raise
                errors = (KeyError, ValueError)
                try:
                    try: throw(KeyError)
                    except errors as caught:
                        result.append(isinstance(caught, LookupError))
                        again()
                except LookupError: result.append('outer')
                try: caught
                except NameError: result.append('gone')
                try:
                    try: raise ValueError('first')
                    finally: again()
                except ValueError as ex: result.append(str(ex))
                try: again()
                except RuntimeError: result.append('empty')
                """, "[true,\"outer\",\"gone\",\"first\",\"empty\"]");
    }

    @Test
    void exceptionNamesDoNotInterceptBuiltinFailures() throws Exception {
        python("""
                result = []
                Original = TypeError
                def invoke(TypeError):
                    def f(x): return x
                    try: f(y=1)
                    except Original: result.append('invalid')
                invoke(42)
                def check(AssertionError):
                    try: assert False
                    except Exception: result.append('failed')
                check(12)
                try: isinstance(1, (int, missingType))
                except NameError: result.append('eager')
                """, "[\"invalid\",\"failed\",\"eager\"]");
    }

    @Test
    void liveViewsRespectKeyOrderAndDictionaryMethodsWinOverKeys() throws Exception {
        python("""
                data = {'8': 1, '3': 2}
                keys, vals, items = data.keys(), data.values(), data.items()
                data.update([('8', 4), ('7', 1)])
                result = [list(keys), sum(vals), sum(n for k, n in items)]
                it = iter(keys)
                result.append(next(it))
                data['items'] = 12
                data['get'] = lambda: 17
                try: next(it)
                except RuntimeError: result.append('resized')
                result.append([data.get('items'), data['get'](), len(data.items())])
                try: [].items()
                except AttributeError: result.append('list')
                """, "[[\"8\",\"3\",\"7\"],7,7,\"8\",\"resized\",[12,17,5],\"list\"]");
    }

    @Test
    void mapFilterAndConsumerFailuresLeaveTheSourceResumable() throws Exception {
        python("""
                result = []
                for it in [map(int, ['1','bad','3']), filter(int, ['1','bad','3'])]:
                    result.append(next(it))
                    try: next(it)
                    except ValueError: result.append(next(it))
                def feed():
                    yield 2
                    yield 'bad'
                    yield 7
                for consume in [sum, max, lambda it: [int(v) for v in it]]:
                    source = feed()
                    try: consume(source)
                    except (ValueError, TypeError): result.append(next(source))
                """, "[1,3,\"1\",\"3\",7,7,7]");
    }

    @Test
    void sortingDrainsTheSourceBeforeCallingTheKeyAndSequencesCompareByContent() throws Exception {
        python("""
                trace = []
                def feed():
                    for n in [10, 2, 2]:
                        trace.append(n)
                        yield n
                def key(n):
                    trace.append(-n)
                    return n
                result = [sorted(feed(), key=key), trace, sorted([[10], [1,3], [1]]),
                          {1, 2} < {3, 2, 1}, {2} <= {1}, len({0, False, 1, True})]
                """, "[[2,2,10],[10,2,2,-10,-2,-2],[[1],[1,3],[10]],true,false,2]");
    }

    @Test
    void generatorCompletionAndOverriddenBreakPreserveTheirProtocols() throws Exception {
        python("""
                def values():
                    yield
                    yield from []
                    return 7
                it = values()
                result = [next(it)]
                try: next(it)
                except StopIteration as ex: result.append(ex.value)
                result.append(next(it, 'done'))
                for item in [1,2]:
                    try: break
                    finally: continue
                else: result.append('finished')
                def broken():
                    yield 3
                    raise StopIteration
                try: list(broken())
                except RuntimeError: result.append('wrapped')
                """, "[null,7,\"done\",\"finished\",\"wrapped\"]");
    }

    @Test
    void stringOperationsValidateTypesLazilyAndHonorDecimalRounding() throws Exception {
        python("""
                result = ['ore'.startswith(('o', None)), 'ore'.endswith(('x','e')),
                          f'{2.5:.0f}', f'{1234:010,d}', '%.2f' % 2.675, '%s' % ('x',)]
                for check in [lambda: 'a'.startswith(1), lambda: 'a'.endswith(('y', 1)),
                              lambda: ','.join(['x', None]), lambda: ' '.join([3]),
                              lambda: '%s%s' % ('x',), lambda: '%s' % ('x', 'y')]:
                    try: check()
                    except TypeError: result.append('invalid')
                """, "[true,true,\"2\",\"00,001,234\",\"2.67\",\"x\",\"invalid\",\"invalid\",\"invalid\",\"invalid\",\"invalid\",\"invalid\"]");
    }

    @Test
    void numericAndRangeOperationsRespectPythonSemantics() throws Exception {
        python("""
                sub = range(0, 30, 2)[1:5:2]
                result = [sub == range(2, 10, 4), range(1, 6, 2) == range(1, 7, 2),
                          sub.start, sub.stop, sub.step, 1.0 // 0.1, divmod(1.0, 0.1)[0],
                          round(2.5), round(3.5), round(2.675, 2)]
                for invalid in [lambda: 0 ** -1, lambda: '3' / 2, lambda: float('0x3')]:
                    try: invalid()
                    except (ZeroDivisionError, TypeError, ValueError): result.append('invalid')
                """, "[true,true,2,10,4,9,9,2,4,2.67,\"invalid\",\"invalid\",\"invalid\"]");
    }

    @Test
    void suspendedHandlersAreIsolatedFromNestedContexts() throws Exception {
        python("""
                result = []
                def gen():
                    try: raise ValueError('inside')
                    except ValueError:
                        yield 1
                        raise
                it = gen()
                result.append(next(it))
                try: raise
                except RuntimeError: result.append('empty')
                try:
                    raise KeyError('outside')
                except KeyError:
                    try: next(it)
                    except ValueError as err: result.append(str(err))
                    try: raise
                    except KeyError: result.append('restored')
                class Quiet:
                    def __enter__(self): return self
                    def __exit__(self, t, e, tb): return t is ValueError
                with Quiet(): raise ValueError('quiet')
                result.append('continued')
                """, "[1,\"empty\",\"inside\",\"restored\",\"continued\"]");
    }

    @Test
    void conditionalDefinitionsAndSelfReadsCannotLeakOuterValues() throws Exception {
        python("""
                result = []
                x = 4
                def augment(): x += 2
                def assign(): x = x + 2
                def annotate(): x: int; return x
                def branch():
                    if False: x = 1
                    return x
                for f in [augment, assign, annotate, branch]:
                    try: f()
                    except UnboundLocalError: result.append('local')
                if False:
                    def missing(): return 1
                try: missing()
                except NameError: result.append('absent')
                result.append(x)
                """, "[\"local\",\"local\",\"local\",\"local\",\"absent\",4]");
    }

    @Test
    void tupleAndSetOperationsPreserveTheLeftTypeAndAliases() throws Exception {
        python("""
                a = (1,)
                before = a
                a += (2,)
                b = a
                a *= 2
                frozen = frozenset([True])
                old = frozen
                frozen |= {2}
                result = [before, b, a, isinstance(a, tuple), isinstance(a * 0, tuple),
                          isinstance(frozen, frozenset), len(old), 1 in frozen,
                          True in ({1, 2} - {2}), True in {1}.copy()]
                for bad in [lambda: (1,) + [2], lambda: None + 3, lambda: 'x' - 2]:
                    try: bad()
                    except TypeError: result.append('invalid')
                try: a[0] = 3
                except TypeError: result.append('immutable')
                """, "[[1],[1,2],[1,2,1,2],true,true,true,1,true,true,true,\"invalid\",\"invalid\",\"invalid\",\"immutable\"]");
    }

    @Test
    void lambdasAndGeneratorsShareTheFunctionArgumentProtocol() throws Exception {
        python("""
                f = lambda *values, **opts: sum(values) + opts.get('more', 0)
                g = lambda x: (yield x + 1)
                result = [f(1, 2, more=4), list(g(x=5))]
                """, "[7,[6]]");
    }

}
