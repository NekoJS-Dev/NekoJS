package com.tkisor.nekojs.core.compiler.python;

import com.tkisor.nekojs.api.compiler.CompileOptions;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class PythonIterationTest {
    private static String compile(String source) throws Exception {
        return PythonToJsCompiler.compile(Path.of("iteration.py"), source, CompileOptions.DEFAULT).code();
    }

    @Test
    void rangeAndDivmodEvaluateEachArgumentOnceInSourceOrder() throws Exception {
        String js = compile("""
                xs = range(first(), stop(), by())
                ys = range(*bounds())
                q = divmod(left(), right())
                """);
        assertTrue(js.contains("__nekoRange(first(), stop(), by())"));
        assertTrue(js.contains("__nekoRange(...__nekoIter(bounds()))"));
        assertTrue(js.contains("__nekoDivmod(left(), right())"));
        for (String call : new String[]{"first()", "stop()", "by()", "bounds()", "left()", "right()"}) {
            assertEquals(2, js.split(java.util.regex.Pattern.quote(call), -1).length, call);
        }
    }

    @Test
    void rangeValidatesArityAndStepBeforeComputingLength() throws Exception {
        String js = compile("""
                a = range(4, 4, 0)
                b = range(1, 9, 2, extra())
                c = range(5, 0, -1)
                """);
        assertTrue(js.contains("__nekoRange(1, 9, 2, extra())"));
        assertTrue(js.contains("args.length > 3"));
        assertTrue(js.contains("Number.isInteger"));
        assertTrue(js.contains("throw new ValueError"));
        assertTrue(js.indexOf("throw new ValueError") < js.indexOf("Math.ceil"));
        assertThrows(IllegalArgumentException.class, () -> compile("range(1, stop=3)"));
    }

    @Test
    void slicesNormalizeNoneAndEvaluateBoundsBeforeTheStep() throws Exception {
        String js = compile("""
                xs[1:None]
                xs[::None]
                xs[::0]
                obj()[start():end():by()]
                """);
        assertTrue(js.contains("__nekoSlice(xs, 1, null, null)"));
        assertTrue(js.contains("__nekoSlice(xs, null, null, null)"));
        assertTrue(js.contains("__nekoSlice(xs, null, null, 0)"));
        assertTrue(js.contains("__nekoSlice(obj(), start(), end(), by())"));
        assertTrue(js.contains("step === null ? 1"));
        assertTrue(js.contains("throw new ValueError"));
    }

    @Test
    void comprehensionInterleavesFilteringAndMappingOverAnyIterable() throws Exception {
        String js = compile("[visit(x) for x in 'ab' if keep(x)]");
        assertTrue(js.contains("for (var x of "));
        assertTrue(js.contains("if (__nekoTruthy(keep(x)))"));
        assertTrue(js.contains("yield visit(x);"));
        assertFalse(js.contains(".filter("));
    }

    @Test
    void generatorAcquiresOnlyTheOutermostIteratorImmediately() throws Exception {
        String js = compile("(y for x in source() if ready(x) for y in nested(x))");
        assertTrue(js.contains(".call(this, __nekoIter(source())[Symbol.iterator]())"));
        assertTrue(js.contains("for (var y of __nekoIter(nested(x)))"));
        assertTrue(js.indexOf("ready(x)") < js.indexOf("nested(x)"));
    }

    @Test
    void shortCircuitReadsOnlyAsFarAsNeededAndDoesNotCloseTheIterator() throws Exception {
        String js = compile("a = any(it)\nb = all(it)");
        assertTrue(js.contains("__nekoQuantify(it, true)"));
        assertTrue(js.contains("__nekoQuantify(it, false)"));
        assertTrue(js.contains("iterator.next()"));
        assertFalse(js.contains("[..."));
    }
}
