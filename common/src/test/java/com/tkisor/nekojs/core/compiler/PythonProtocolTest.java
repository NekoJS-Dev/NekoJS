package com.tkisor.nekojs.core.compiler;

import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.api.module.ModuleType;
import com.tkisor.nekojs.core.compiler.python.PythonToJsCompiler;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static com.tkisor.nekojs.core.compiler.CompilerSemanticsTest.python;
import static org.junit.jupiter.api.Assertions.*;

class PythonProtocolTest {
    @Test void classSuiteSeesEarlierFieldsButMethodBodiesResolveTheirOwnScope() throws Exception {
        python("""
                a = 100
                class C:
                    a = 2
                    if True: b = a + 3
                    def read(self, default=a): return [default, a]
                    a += 1
                    c = a
                    x, y = 7, 8
                    class Nested:
                        value = 12
                result = [C.b, C.c, C().read(), a, C.x + C.y, C.Nested.value]
                """, "[5,3,[2,100],100,15,12]");
    }

    @Test void truthAndIndexOperationsDispatchOnTheType() throws Exception {
        python("""
                class Inactive:
                    def __bool__(self): return False
                    def __len__(self): return 4
                    def __getitem__(self, key): return key
                class Empty:
                    def __len__(self): return 0
                class Invalid:
                    def __bool__(self): return 1
                x = Inactive()
                x.__bool__ = lambda: True
                result = [bool(x), not x, 'bad' if x else 'ok', any([x]), all([x]), len(x), bool(Empty()), x[1,2]]
                try: bool(Invalid())
                except TypeError: result.append('invalid')
                """, "[false,true,\"ok\",false,false,4,false,[1,2],\"invalid\"]");
    }

    @Test void dictionaryAndSetKeysShareEqualityAndHandleHashCollisions() throws Exception {
        python("""
                class Key:
                    def __init__(self, value): self.value = value
                    def __eq__(self, other): return self.value == other.value
                    def __hash__(self): return 7
                a, b = (1, (2,)), (True, (2,))
                d = {a:'first', Key(1):3, Key(2):4}
                d[b] = 'last'
                result = [d.get(a), len(d), d[Key(1)], d[Key(2)], len({a,b}), len({Key(1),Key(2),Key(1)})]
                del d[b]
                result.append(a in d)
                for invalid in [[], {}, ([],), set()]:
                    try: d[invalid] = 1
                    except TypeError: result.append('invalid')
                """, "[\"last\",3,3,4,1,2,false,\"invalid\",\"invalid\",\"invalid\",\"invalid\"]");
    }

    @Test void userIteratorsCallablesAndReflectedOperationsWorkAsValues() throws Exception {
        python("""
                class Counter:
                    def __init__(self): self.n = 0
                    def __iter__(self): return self
                    def __next__(self):
                        if self.n > 1: raise StopIteration
                        self.n += 1
                        return self.n
                    def __call__(self, x): return self.n + x
                    def __getattr__(self, field): return field
                    def __radd__(self, x): return x + self.n
                    def __matmul__(self, x): return x * self.n
                c = Counter()
                result = [list(c), c(3), 4 + c, c @ 5, c.missing, next(c, 'done')]
                """, "[[1,2],5,6,10,\"missing\",\"done\"]");
    }

    @Test void specialValuesRemainHashableInsideCompositeKeys() throws Exception {
        python("""
                WeakMap = 7
                d = {(..., NotImplemented): WeakMap}
                result = [d[(Ellipsis, NotImplemented)], repr(...), str(NotImplemented)]
                """, "[7,\"Ellipsis\",\"NotImplemented\"]");
    }

    @Test void integerPromotionPrecedesPrecisionLossAndSafeResultsStayPortable() throws Exception {
        python("""
                n = 2 ** 53
                result = [n == n + 1, n + 1 - n, len({n,n+1}), 9007199254740991 + 2 - 9007199254740991]
                result.append(str((1 << 100) * -3 // 5))
                result.append((1 << 100) * -3 % 5)
                result.append(str(int("1_0000_0000_0000_0000",16)))
                result.append(hex(0xffff_ffff_ffff_ffff))
                result.append(f'{n+1:020d}')
                result.append([pow(2, 20, 7), pow(3, -1, 5), pow(2, 3, -5)])
                """, "[false,1,2,2,\"-760590360136937640898021923226\",2,\"18446744073709551616\",\"0xffffffffffffffff\",\"00009007199254740993\",[4,2,-2]]");
    }

    @Test void assignmentTargetsAndScopesRetainTheirStorageLocation() throws Exception {
        python("""
                n = 8
                def outer():
                    n = 2
                    def update():
                        nonlocal n
                        n += 4
                    def module():
                        global n
                        n = n + 3
                    update()
                    module()
                    return n
                a = [1, 2, 3, 4]
                b = a
                a[1:3] = [7]
                a[1:2] += [8, 9]
                del a[::-2]
                result = [outer(), n, b, a is b]
                try: a[::2] = [1, 2]
                except ValueError: result.append('size')
                """, "[6,11,[7,9],true,\"size\"]");
    }

    @Test void parameterKindsAndPropertySettersUseTheSelectedFunction() throws Exception {
        python("""
                def f(a, /, b=1, *rest, c, d=3, **other): return [a,b,rest,c,d,other]
                class C:
                    @property
                    def value(self): return self.v
                    @value.setter
                    def value(self, v): self.v = v + 1
                c = C()
                c.value = 4
                result = [f(1,2,3,4,c=5,a=8), c.value]
                try: f(1)
                except TypeError: result.append("missing")
                """, "[[1,2,[3,4],5,3,{\"a\":8}],5,\"missing\"]");
    }

    @Test void builtinsKeepIdentityAndAliasesValidateArguments() throws Exception {
        python("""
                result = [type(1) is int, type(1.0) is float, type([]) is list, type(True) is bool]
                read = ord
                result.append(read('🍊'))
                for value in ['', 'xy']:
                    try: read(value)
                    except TypeError: result.append('invalid')
                result.append('π-x-π'.strip('π-'))
                result.append('Straße'.casefold())
                result.append('ore_copper'.removeprefix('ore_').removesuffix('er'))
                result.append(list(map(lambda a,b:a+b, [1,2], [2,3])))
                try: list(zip([], [1], strict=True))
                except ValueError: result.append('short')
                """, "[true,true,true,true,127818,\"invalid\",\"invalid\",\"x\",\"strasse\",\"copp\",[3,5],\"short\"]");
    }

    @Test void generatorsDelegateSendThrowAndCloseAndRunFinally() throws Exception {
        python("""
                result = []
                def inner():
                    try:
                        x = yield 1
                        yield x
                    except ValueError:
                        yield 4
                    finally:
                        result.append('clean')
                def outer(): yield from inner()
                g = outer()
                result.append(next(g))
                result.append(g.send(3))
                result.append(g.throw(ValueError))
                g.close()
                g.close()
                """, "[1,3,4,\"clean\"]");
    }

    @Test void patternsCaptureWholeSubjectsAndReadQualifiedValues() throws Exception {
        python("""
                class Keys:
                    ID = 'ore'
                    KIND = 2
                result = []
                match (2, 5):
                    case [Keys.KIND, n] as pair: result.append(n + pair[0])
                match {'ore':12}:
                    case {Keys.ID:n}: result.append(n)
                match [1, 2, 3]:
                    case x, *rest: result.append(x + len(rest))
                result.append("{0[0]:03d} {label!r} {{ok}}".format([12], label="x"))
                result.append("{:{}}".format(7, 4))
                """, "[7,12,3,\"012 'x' {ok}\",\"   7\"]");
    }

    @Test void typedAliasesAndGenericDeclarationsProjectWithoutEvaluatingAnnotations() {
        var api = PythonToJsCompiler.describe(Path.of("lib.py"), """
                import typing as ty
                from typing import List as Entries
                type Pair[T] = tuple[T, T]
                def first[T](items: Entries[T]) -> ty.Optional[T]: return items[0]
                async def count(items: ty.List[int]) -> int: return len(items)
                """);
        assertEquals("Pair", api.types().getFirst().name());
        var type = new ModuleType.Named("T");
        assertEquals(new ModuleType.Tuple(List.of(type, type)), api.types().getFirst().type());
        var first = assertInstanceOf(ModuleType.Function.class, api.values().getFirst().type()).signatures().getFirst();
        assertEquals(List.of("T"), first.typeParameters());
        assertEquals(new ModuleType.Array(type), first.parameters().getFirst().type());
        assertEquals(new ModuleType.Union(List.of(type, ModuleType.Primitive.NULL)), first.returns());
        var count = assertInstanceOf(ModuleType.Function.class, api.values().getLast().type()).signatures().getFirst();
        assertEquals(new ModuleType.Named("Promise", List.of(ModuleType.Primitive.INT)), count.returns());
    }

    @Test void formattingUnpackingAndNamedEscapesRetainTheirPythonValues() throws Exception {
        python("""
                x, width = 3, 4
                rows = [[1, 2], [3]]
                result = [f'{x=}', f'{x:{width}}', '\\N{GREEK SMALL LETTER ALPHA}', ... is Ellipsis]
                result.append([*row for row in rows])
                result.append(sum((*row for row in rows)))
                result.append({**entry for entry in [{'k':1}, {'k':2}]})
                result.append(len({*row for row in rows}))
                """, "[\"x=3\",\"   3\",\"α\",true,[1,2,3],6,{\"k\":2},3]");
    }

    @Test void promisesAndAsyncContextManagersRunInTheSameGuestRealm() {
        String code = PythonToJsCompiler.compile(Path.of("async.py"), """
                result = []
                class Manager:
                    async def __aenter__(self): return 4
                    async def __aexit__(self, a, b, c): result.append("exit")
                async def items():
                    yield 1
                    yield 2
                async def add(x, y): return x + y
                async def run():
                    async with Manager() as n:
                        async for item in items():
                            result.append(await add(n, item))
                run()
                """, CompileOptions.DEFAULT).code().replaceFirst("\\nexport \\{[^}]*};\\s*$", "");
        try (var evaluation = CompilerExecutionAssertions.eval(code + "\n;result")) {
            var result = evaluation.value();
            assertEquals(3, result.getArraySize());
            assertEquals(5, result.getArrayElement(0).asInt());
            assertEquals(6, result.getArrayElement(1).asInt());
            assertEquals("exit", result.getArrayElement(2).asString());
        }
    }
}
