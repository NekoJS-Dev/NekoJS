package com.tkisor.nekojs.core.compiler.python;

import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.api.compiler.NekoCompileException;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PythonLiteralTest {

    @Test
    void escapesConsumeExactlyTheirDigitsAndPreserveUnknownEscapes() {
        assertString("'\\x41\\u4e2d\\U0001f600\\101'", "A中😀A");
        assertString("'\\010\\07\\0\\1234'", "\b\007\0S4");
        assertString("'\\q\\w\\8\\9'", "\\q\\w\\8\\9");
        assertString("u'a\\\nb'", "ab");
        assertString("'a\\\r\nb'", "ab");
    }

    @Test
    void rawStringsPreserveSlashPairsAndEscapedDelimiters() {
        assertString("r\"a\\\"b\"", "a\\\"b");
        assertString("R'foo\\\\'", "foo\\\\");
        assertString("r'a\\\nb'", "a\\\nb");
        assertString("r'\\x41\\u4e2d'", "\\x41\\u4e2d");
        assertThrows(NekoCompileException.class, () -> token("r'foo\\'"));
    }

    @Test
    void invalidEscapesPointAtTheBackslash() {
        for (String escape : new String[]{"\\x4", "\\u12", "\\u1zz0", "\\U00110000", "\\Uffffffff", "\\N{UNKNOWN}"}) {
            NekoCompileException e = assertThrows(NekoCompileException.class, () -> token("'a" + escape + "'"), escape);
            assertEquals(1, e.line(), escape);
            assertEquals(3, e.column(), escape);
        }
    }

    @Test
    void rawFormattedStringsKeepBackslashesAndEscapedBracesStayLiteral() throws Exception {
        assertEquals("var x = `\\\\n${__nekoPyStr(v)}`;", emit("rf'\\n{v}'"));
        assertEquals(emit("rf'\\n{v}'"), emit("Fr'\\n{v}'"));
        assertEquals(emit("f'{{v}}'"), emit("f'\\x7bv\\x7d'"));
        assertEquals("var x = \"A中😀A\";", emit("'\\x41\\u4e2d\\U0001f600\\101'"));
    }

    @Test
    void numericGroupsAndBasesKeepTheirValues() throws Exception {
        assertEquals("var x = 10;", emit("0b_10_10"));
        assertEquals("var x = 15;", emit("0O17"));
        assertEquals("var x = 255;", emit("0x_FF"));
        assertEquals("var x = 1000000;", emit("1_000_000"));
        assertEquals("var x = 0;", emit("0_0"));
        assertEquals("var x = 125.0;", emit("01.2_5e+0_2"));
        assertEquals("var x = 0.5;", emit(".5"));
        assertEquals("var x = 1.0;", emit("1."));
    }

    @Test
    void malformedLiteralsAreNotRepairedByRemovingSeparators() {
        for (String literal : new String[]{"1__2", "1_", "0123", "0_1", "1._2", "1_.1", "1e_2", "1e+",
                "1e2_", "0x", "0b2", "0o8", "0x__f", "0xfg", "0b1_2", "0o77_"}) {
            invalidNumber(literal);
        }
    }

    @Test
    void integerRangeIsConsistentAcrossBases() throws Exception {
        assertEquals("var x = 9007199254740991;", emit("9_007_199_254_740_991"));
        assertEquals("var x = 9007199254740991;", emit("0x1f_ffff_ffff_ffff"));
        assertEquals("var x = 9007199254740992n;", emit("0x20_0000_0000_0000"));
        assertEquals("var x = 9007199254740993n;", emit("9007199254740993"));
        assertEquals("var x = 18446744073709551615n;", emit("0xffff_ffff_ffff_ffff"));
        assertEquals("var x = 18446744073709551615n;", emit("18446744073709551615"));
        assertTrue(invalidNumber("1".repeat(16385)).getMessage().contains("too long"));
    }

    private static NekoCompileException invalidNumber(String literal) {
        NekoCompileException e = assertThrows(NekoCompileException.class,
                () -> new PythonLexer("\nx = " + literal + "\n").tokenize(), literal);
        assertEquals(2, e.line(), literal);
        assertEquals(5, e.column(), literal);
        return e;
    }

    private static void assertString(String source, String expected) {
        PythonToken token = token(source);
        assertEquals(PythonToken.Type.STRING, token.type(), source);
        assertEquals(expected, token.text(), source);
    }

    private static PythonToken token(String source) {
        return new PythonLexer(source).tokenize().getFirst();
    }

    private static String emit(String literal) throws Exception {
        String output = PythonToJsCompiler.compile(Path.of("literal.py"), "x = " + literal, CompileOptions.DEFAULT).code();
        return output.lines().filter(line -> line.startsWith("var x = ")).findFirst().orElseThrow();
    }
}
