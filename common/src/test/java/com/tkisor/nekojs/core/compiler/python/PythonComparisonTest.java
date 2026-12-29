package com.tkisor.nekojs.core.compiler.python;

import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.core.compiler.python.ast.PythonNode;
import com.tkisor.nekojs.core.compiler.source.SourceText;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class PythonComparisonTest {
    private static PythonNode expression(String source) {
        var text = new SourceText(null, source, true);
        var parser = new PythonParser(new PythonLexer(text).tokenize(), new PythonOrigins(text));
        var module = parser.parseModule();
        return ((PythonNode.ExprStmt) module.body().getFirst()).expr();
    }

    private static String compile(String source) throws Exception {
        return PythonToJsCompiler.compile(Path.of("compare.py"), source, CompileOptions.DEFAULT).code();
    }

    @Test
    void parenthesesKeepTheInnerComparisonSeparate() throws Exception {
        var chain = assertInstanceOf(PythonNode.Compare.class, expression("a < b < c"));
        var outer = assertInstanceOf(PythonNode.Compare.class, expression("(a < b) < c"));
        assertEquals(2, chain.steps().size());
        assertEquals(1, outer.steps().size());
        assertInstanceOf(PythonNode.Compare.class, outer.left());
        String js = compile("(1 < 2) == True");
        assertTrue(js.stripTrailing().endsWith("__nekoEqual(__nekoOrder(1, 2, \"<\"), true);"), js);
    }

    @Test
    void eachOperandIsReadOnceAndLaterCallsStayBehindShortCircuitChecks() throws Exception {
        String js = compile("first() < middle() <= later() != last()");
        int previous = -1;
        for (String call : new String[]{"first()", "middle()", "later()", "last()"}) {
            int position = js.indexOf(call);
            assertTrue(position > previous, js);
            assertEquals(position, js.lastIndexOf(call), js);
            previous = position;
        }
        assertEquals(2, js.substring(js.indexOf("first()")).split("&&", -1).length - 1, js);
        assertTrue(js.indexOf("&&", js.indexOf("first()")) < js.indexOf("later()"), js);
        assertTrue(js.lastIndexOf("&&") < js.indexOf("last()"), js);
    }

    @Test
    void membershipAndIdentityUseTheSameOperatorsAnywhereInTheChain() throws Exception {
        String js = compile("a is b not in buckets is not c");
        assertTrue(js.contains("const __nekoIn ="), js);
        assertTrue(js.contains("!__nekoIn("), js);
        assertTrue(js.contains("==="), js);
        assertTrue(js.contains("!== c"), js);
        String chain = js.substring(js.lastIndexOf("!__nekoIn("));
        assertFalse(chain.contains(" is "), js);
        assertFalse(chain.contains(" not in "), js);
    }

    @Test
    void propertyAccessIsNotRepeatedAndDoesNotCaptureAnOuterName() throws Exception {
        String js = compile("__nekoCmp < obj.value <= __nekoCmp1");
        assertTrue(js.contains("__nekoOrder(__nekoCmp, "), js);
        assertTrue(js.contains(", __nekoCmp1, \"<=\")"), js);
        assertEquals(js.indexOf("__nekoAttr(obj, \"value\")"), js.lastIndexOf("__nekoAttr(obj, \"value\")"), js);
        assertTrue(js.contains("__nekoAttr(obj, \"value\")"), js);
        assertFalse(js.contains("let __nekoCmp;"), js);
        assertFalse(js.contains("let __nekoCmp1;"), js);
    }

    @Test
    void discoveryIncludesAllRightOperandsAndKeepsLiteralMembershipCompact() throws Exception {
        String js = compile("'a' in 'abc' in ['abc']");
        assertTrue(js.contains("__nekoIn(\"a\", \"abc\")"), js);
        assertTrue(js.contains("__nekoIn(\"abc\", [\"abc\"])"), js);
        String calls = compile("a < b < len(c)");
        assertTrue(calls.contains("const __nekoLen ="), calls);
        assertFalse(calls.contains("const __nekoIn ="), calls);
    }

    @Test
    void suspendingOperandsRemainInAGenerator() throws Exception {
        String js = compile("def g():\n    return 0 < (yield 1) < (yield 2)");
        assertTrue(js.contains("__nekoGenerator, function*("), js);
        assertFalse(js.substring(js.lastIndexOf("function*(")).contains("yield*"), js);
        assertTrue(js.contains("yield 1"), js);
        assertEquals(js.indexOf("yield 1"), js.lastIndexOf("yield 1"), js);
        assertTrue(js.indexOf("&&") < js.indexOf("yield 2"), js);
    }
}
