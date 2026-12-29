package com.tkisor.nekojs.core.compiler;

import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.core.compiler.python.PythonToJsCompiler;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PythonAssignmentTest {
    private String compile(String source) throws Exception {
        return PythonToJsCompiler.compile(Path.of("assign.py"), source, CompileOptions.DEFAULT).code();
    }

    private static void onceInOrder(String js, String... calls) {
        int previous = -1;
        for (String call : calls) {
            int at = js.indexOf(call);
            assertTrue(at > previous, js);
            assertEquals(at, js.lastIndexOf(call), js);
            previous = at;
        }
    }

    @Test
    void ordinaryAssignmentEvaluatesValueBeforeTarget() throws Exception {
        String js = compile("get_obj()[index()] = rhs()");
        onceInOrder(js, "rhs()", "get_obj()", "index()");
        String attrs = compile("get_obj().field = rhs()");
        onceInOrder(attrs, "rhs()", "get_obj()");
    }

    @Test
    void augmentedAssignmentCapturesOneSlotBeforeReadingTheValue() throws Exception {
        for (String op : new String[] {"+=", "*=", "/=", "//=", "%=", "-=", "|="}) {
            String js = compile("get_obj()[index()] " + op + " rhs()");
            onceInOrder(js, "get_obj()", "index()", "rhs()");
            if (op.equals("+=")) {
                assertTrue(Pattern.compile("__nekoSetItem\\((\\w+), (\\w+), __nekoIAdd\\(__nekoGetItem\\(\\1, \\2\\), rhs\\(\\)\\)\\);").matcher(js).find(), js);
            }
        }
        String attr = compile("get_obj().field += rhs()");
        onceInOrder(attr, "get_obj()", "rhs()");
        assertTrue(Pattern.compile("(\\w+\\.field) = __nekoIAdd\\(\\1, rhs\\(\\)\\);").matcher(attr).find(), attr);
    }

    @Test
    void negativeAndComputedIndicesUpdateTheOriginalArray() throws Exception {
        String js = compile("xs[-1] = 5\nxs[index()] += 3");
        assertFalse(js.contains(".slice("), js);
        assertTrue(js.contains("if (Array.isArray(obj))"), js);
        assertTrue(js.contains("if (key < 0) key += obj.length;"), js);
        assertTrue(js.contains("throw new IndexError("), js);
        assertTrue(Pattern.compile("const (\\w+) = xs;\\s+const (\\w+) = \\(-1\\);\\s+__nekoSetItem\\(\\1, \\2, ").matcher(js).find(), js);
        onceInOrder(js, "index()");
    }

    @Test
    void unpackingStoresInOrderWithoutDeclaringProperties() throws Exception {
        String js = compile("xs[0], xs[1] = xs[1], xs[0]");
        assertFalse(js.contains("var [xs["), js);
        assertTrue(js.contains("__nekoUnpack(__nekoTuple([__nekoGetItem(xs, 1), __nekoGetItem(xs, 0)]), 2)"), js);
        assertTrue(Pattern.compile("__nekoSetItem\\(\\w+, \\w+, (\\w+)\\[0]\\);[\\s\\S]+__nekoSetItem\\(\\w+, \\w+, \\1\\[1]\\);").matcher(js).find(), js);
        String nested = compile("left().field, (x, right()[index()]) = source()");
        onceInOrder(nested, "source()", "left()", "right()", "index()");
    }

    @Test
    void unpackingChecksBothArityErrorsAndBindsListNames() throws Exception {
        String js = compile("[a, b] = values()");
        assertTrue(js.contains("var [a, b] = __nekoUnpack(values(), 2);"), js);
        assertTrue(js.contains("too many values to unpack"), js);
        assertTrue(js.contains("not enough values to unpack"), js);
        assertTrue(js.contains("export { a, b };"), js);
    }

    @Test
    void invalidTargetsAndSliceWritesFailAtTheAssignmentLine() {
        for (String assignment : new String[] {"xs[1:] = [4]", "xs[::2] += data", "a, xs[:] = data", "call() = 1", "a, b += data"}) {
            var error = assertThrows(IllegalArgumentException.class, () -> compile("xs = [1,2,3]\n" + assignment));
            assertTrue(error.getMessage().contains("assignment"), error.getMessage());
            assertTrue(error.getMessage().contains("line 2"), error.getMessage());
        }
    }

    @Test
    void generatedBindingsDoNotOverwritePythonBindings() throws Exception {
        String js = compile("__neko_py_t0 = 10\n__nekoItemIndex = 1\n__nekoUnpack = 2\na = b = seed()\nxs[0], c = pair()");
        onceInOrder(js, "__neko_py_t0 =", "__nekoItemIndex =", "__nekoUnpack =", "seed()", "pair()");
        assertTrue(Pattern.compile("(\\w+) = seed\\(\\);\\s+var a = \\1;\\s+var b = \\1;").matcher(js).find(), js);
    }
}
