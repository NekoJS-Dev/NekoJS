package com.tkisor.nekojs.core.module.esm;

import com.tkisor.nekojs.core.compiler.NekoSourceLexerBase;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/// Checks how preceding syntax distinguishes a regular expression from division,
/// including a regex immediately after a function body.
class NekoEsmParserRegexTest {

    @Test
    void lineTerminationAndPositionsFollowJavaScriptRules() {
        for (String separator : new String[]{"\r", "\n", "\r\n", "\u2028", "\u2029"}) {
            String code = "// export const hidden = 0" + separator + "  export const value = 42";
            NekoEsmModuleAst ast = new NekoEsmParser(Path.of("test.js"), code).parse();
            assertEquals(1, ast.exports().size());
            var diagnostic = NekoEsmDiagnostic.fromSource(null, code, ast.exports().getFirst().span(), "test");
            assertEquals(2, diagnostic.line());
            assertEquals(3, diagnostic.column());
        }
    }

    @Test
    void decimalPointsCannotHideTheNextModuleStatement() {
        for (String expression : new String[]{"1.", "1_234.", "obj2.\nexport", "_1.export", "1.2.import"}) {
            String code = "const x = " + expression + "\nexport { x }";
            var ast = new NekoEsmParser(Path.of("test.js"), code).parse();
            assertEquals(1, ast.exports().size(), code);
            assertEquals(code.lastIndexOf("export"), ast.exports().getFirst().span().start(), code);
        }
    }

    @Test
    void looksLikeRegexStartAfterCloseBrace() {
        String s = "}/x/";
        assertTrue(NekoSourceLexerBase.looksLikeRegexStart(s, s.length(), 1));
    }

    @Test
    void looksLikeRegexStartAfterOpenBraceAndOperators() {
        assertTrue(looksAt(0, "{ /x/"));
        assertTrue(looksAt(0, "= /x/"));
        assertTrue(looksAt(0, "( /x/"));
        assertTrue(looksAt(0, ", /x/"));
        assertTrue(looksAt(0, "; /x/"));
        assertTrue(looksAt(0, "[ /x/"));
    }

    @Test
    void looksLikeRegexStartFalseAfterOperand() {
        assertFalse(looksAt(0, "a / x"));
        assertFalse(looksAt(0, "1 / 2"));
        assertFalse(looksAt(0, ") / 2"));
    }

    @Test
    void parseRegexAfterFunctionCloseBraceDoesNotThrow() {
        String src = "function f() { return 1 }\n/x/.test('y')";
        assertDoesNotThrow(() -> new NekoEsmParser(Path.of("test.js"), src).parse());
    }

    @Test
    void parseRegexContainingBraceDoesNotConfuseScopeTracking() {
        // A brace inside the regex must not close a block.
        String src = "function f() { return 1 }\n/}/.test('}')";
        NekoEsmModuleAst ast = assertDoesNotThrow(
                () -> new NekoEsmParser(Path.of("test.js"), src).parse());
        assertNotNull(ast);
    }

    @Test
    void skippedSyntaxDoesNotChangeStatementOrScopeBoundaries() {
        String src = """
                export function f() {
                    const pattern = /[},;]/, local = 1; /* } */
                }
                export const text = `await; }`; // await
                const ratio = 6 / 2, after = 'import("ignored")';
                """;
        NekoEsmModuleAst ast = new NekoEsmParser(Path.of("test.js"), src).parse();

        assertEquals(2, ast.exports().size());
        assertFalse(ast.topLevelAwait());
        assertTrue(ast.runtimeExpressions().isEmpty());
        assertTrue(ast.localBindings().stream().anyMatch(binding -> binding.name().equals("local") && binding.scopeId() != 0));
        assertTrue(ast.hasLocalBinding("after"));
    }

    private static boolean looksAt(int ignored, String src) {
        int slash = src.indexOf('/');
        return NekoSourceLexerBase.looksLikeRegexStart(src, src.length(), slash);
    }
}
