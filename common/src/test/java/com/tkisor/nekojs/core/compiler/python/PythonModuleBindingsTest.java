package com.tkisor.nekojs.core.compiler.python;

import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.api.compiler.NekoCompileException;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class PythonModuleBindingsTest {
    private static String compile(String file, String source) throws Exception {
        return PythonToJsCompiler.compile(Path.of(file), source, CompileOptions.DEFAULT).code();
    }

    private static String py(String source) throws Exception {
        return compile("main.py", source);
    }

    @Test
    void siblingModulesAgreeOnPublicNames() throws Exception {
        String provider = compile("lib.py", """
                case = 4
                def delete(x):
                    return x
                class default:
                    pass
                _private = 2
                """);
        String consumer = py("""
                from lib import case, delete as remove, default
                import lib
                result = remove(lib.case)
                """);
        assertTrue(provider.contains("export { __neko$case as case, __neko$delete as delete, __neko$default as default, _private };"), provider);
        assertTrue(consumer.contains("import { case as __nekoImport$case, delete as __nekoImport$remove, default as __nekoImport$default } from './lib';"), consumer);
        assertTrue(consumer.contains("var result = remove(lib.case);"), consumer);
    }

    @Test
    void callsRespectImportsDefinitionsAndLocalShadowing() throws Exception {
        String js = py("""
                from lib import size as len, print, range, str
                import pkg.tools as t
                a = [len(xs), print(xs), range(1), str(xs)]
                b = [t.append(1), t.upper(), t.join(xs), t.replace(1)]
                def local(t):
                    return t.upper()
                """);
        assertTrue(js.contains("[len(xs), print(xs), range(1), str(xs)]"), js);
        assertTrue(js.contains("[t.append(1), t.upper(), t.join(xs), t.replace(1)]"), js);
        assertTrue(js.contains("return __nekoMethod(t, \"upper\", __nekoMethod_upper, 0, 0)();"), js);
        assertFalse(js.contains("__nekoLen") || js.contains("__nekoPyStr") || js.contains("__nekoReplace"), js);

        js = py("def len(x):\n    return x\nsize = len(a)\n");
        assertTrue(js.contains("var size = len(a);"), js);
        js = py("def f(len):\n    return len(a)\nsize = len(a)\n");
        assertTrue(js.contains("return len(a);"), js);
        assertTrue(js.contains("var size = __nekoLen(a);"), js);
    }

    @Test
    void shadowedExceptionNamesAreLocalToTheirScope() throws Exception {
        String js = py("def f(ValueError):\n    return ValueError(1)\nx = ValueError('outside')\n");
        assertTrue(js.contains("return __neko$ValueError(1);"), js);
        assertTrue(js.contains("var x = new ValueError(\"outside\");"), js);
        js = py("from lib import ValueError\nx = ValueError(1)\ny = a + b\n");
        assertTrue(js.contains("var __neko$ValueError = __nekoImport$ValueError;"), js);
        assertTrue(js.contains("var x = __neko$ValueError(1);"), js);
    }

    @Test
    void repeatedImportsAreUniqueAndConflictsPointToBothStatements() throws Exception {
        String js = py("import lib\nimport lib\nfrom a import x, x, y\nfrom a import x\n");
        assertEquals("import * as lib from './lib';\nimport { x as __nekoImport$x, y as __nekoImport$y } from './a';\nvar x = __nekoImport$x;\nvar y = __nekoImport$y;\n", js);
        for (String src : new String[]{"import a.shared\nimport b.shared",
                "from a import x\nfrom b import y as x", "from a import x\nx = 2",
                "x = 2\nfrom a import x", "from a import x\nx += 1", "from a import x\ndef x():\n    pass"}) {
            NekoCompileException error = rejected(src, 2);
            assertTrue(error.getMessage().contains("line 1"), error.getMessage());
        }
    }

    @Test
    void generatedHelpersAndTemporariesCannotCaptureUserBindings() throws Exception {
        String js = py("from lib import __nekoLen, __neko_py_t0\na = b = len(xs)\nresult = __neko_py_t0\n");
        assertTrue(js.contains("var __neko$__nekoLen = __nekoImport$__nekoLen;"), js);
        assertTrue(js.contains("var __neko$__neko_py_t0 = __nekoImport$__neko_py_t0;"), js);
        assertTrue(js.contains("var result = __neko$__neko_py_t0;"), js);
        assertTrue(js.contains("__nekoLen(xs)"), js);
    }

    @Test
    void futureAnnotationsOnlyAffectsTheModuleHeader() throws Exception {
        String doc = "'doc'\n";
        String body = "x: list[int] = []\n";
        assertEquals(py(doc + body), py(doc + "from __future__ import annotations\n" + body));
        assertTrue(py("import __future__").contains("from './__future__'"));
        assertTrue(py("from typing import List\nx: List[int] = []").contains("from './typing'"));
        rejected("x = 1\nfrom __future__ import annotations", 2);
        rejected("from __future__ import imaginary", 1);
        rejected("from __future__ import annotations as alias", 1);
        rejected("from __future__ import annotations\nx = annotations", 2);
    }

    @Test
    void parenthesizedImportListsAllowTrailingCommasButRequireNames() throws Exception {
        assertEquals(py("from lib import case, b as c"), py("from lib import (\n    case,\n    b as c,\n)"));
        assertEquals(py("from lib import x"), py("from lib import (x)"));
        assertEquals(py("x = 1"), py("from nekojs import (Item, Block,)\nx = 1"));
        assertEquals(py("x = 1"), py("from __future__ import (annotations,)\nx = 1"));
        for (String names : new String[]{"()", "(a", "(a,,)", "(a, *)", "(*)", "(a) as b", "a,"}) {
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> py("from lib import " + names), names);
            assertTrue(error.getMessage().contains("line 1"), error.getMessage());
        }
    }

    private static NekoCompileException rejected(String code, int line) {
        IllegalArgumentException outer = assertThrows(IllegalArgumentException.class, () -> py(code), code);
        NekoCompileException cause = assertInstanceOf(NekoCompileException.class, outer.getCause());
        assertEquals(line, cause.line(), cause.getMessage());
        return cause;
    }
}
