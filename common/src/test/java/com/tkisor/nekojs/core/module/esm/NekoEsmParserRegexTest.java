package com.tkisor.nekojs.core.module.esm;

import com.tkisor.nekojs.core.compiler.NekoSourceLexerBase;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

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
    void moduleBindingsIncludeCommentedAndGeneratorDeclarations() {
        for (String source : new String[]{
                "const /* local */ require = id => id;",
                "let // local\n require;",
                "const first /* init */ =\n 0, /* another */ require = 1;",
                "const first = 1 +\n 2, require = 1;",
                "const first = load\n (1), require = 1;",
                "const { alias /* key */ : /* } */ require } = obj;",
                "const [first = 1 /*,]*/, /* alias */ require] = xs;",
                "const [first = /[,\\]]/, require] = xs;",
                "function* require() {}",
                "async /* test */ function /* a */ * /* b */ require() {}",
                "const n = 0 // previous statement\nfunction require() {}",
                "const re = /a/\nfunction require() {}",
                "class /* local */ require {}",
                "for (var require of []) {}",
                "export default function* require() {}",
                "import { load as require } from './local.mjs';"
        }) {
            assertTrue(new NekoEsmParser(Path.of("test.mjs"), source).parse().hasLocalBinding("require"), source);
        }
    }

    @Test
    void expressionNamesAndLoopLexicalsDoNotEscapeToModuleScope() {
        for (String source : new String[]{
                "const f = function require() {};",
                "const g =\n async /* test */ function* require() {};",
                "const C = class require {};",
                "const f = ready ? function require() {} : null;",
                "const f = [function require() {}];",
                "const f = () => class require {};",
                "const f = function\n () /* ) */ {\n var require; };",
                "const f = () => /* local */ { var require; };",
                "const f = 1 /\n function require() {};",
                "const f = { /* local */ m /* parameters */ () { var require; } };",
                "const f = { 'm'() { var require; } };",
                "class C { static /* local */ { var require; } }",
                "for (const require of []) {}",
                "for ( /* key */ let require in obj) {}",
                "for (let require = 0; require < 1; require++) {}",
                "for (; function require() {}; ) { break; }",
                "const {require /* key */ : own} = obj;"
        }) {
            assertFalse(new NekoEsmParser(Path.of("test.mjs"), source).parse().hasLocalBinding("require"), source);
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

    @Test
    void runtimeImportsSurviveExportDeclarationsWithoutRewritingMethodNames() {
        String src = """
                export const loader = { import(id) { return id } }
                export function load(id) { return import /* request */ (loader.import(id)) }
                export const resolved = import.meta.resolve('addon:one')
                export const dep = await import('addon:two')
                """;
        var ast = new NekoEsmParser(Path.of("test.mjs"), src).parse();
        assertTrue(ast.topLevelAwait());
        assertEquals(List.of(NekoEsmRuntimeExpressionKind.DYNAMIC_IMPORT, NekoEsmRuntimeExpressionKind.IMPORT_META,
                        NekoEsmRuntimeExpressionKind.DYNAMIC_IMPORT),
                ast.runtimeExpressions().stream().map(NekoEsmRuntimeExpression::kind).toList());
        assertEquals("addon:two", ast.runtimeExpressions().getLast().specifier());
    }

    private static boolean looksAt(int ignored, String src) {
        int slash = src.indexOf('/');
        return NekoSourceLexerBase.looksLikeRegexStart(src, src.length(), slash);
    }

    @Test
    void awaitFollowsFunctionBoundariesInsteadOfDelimiterDepth() {
        for (String body : List.of(
                "const f = async () => await work()",
                "export const f = async () => (await work())",
                "export const f = { async call() { if (true) await work() } }",
                "const f = (async () => { const g = async () => await work(); return g() })",
                "const f = { await: 1, import() {}, get meta() { return this.await } }",
                "const f = `await ${async () => await work()}`",
                "const f = () => /await import(x)/")) {
            assertFalse(new NekoEsmParser(Path.of("a.js"), body).parse().topLevelAwait(), body);
        }
        for (String body : List.of(
                "if (true) { await work() }", "const a = (await work())",
                "export const a = [await work()]",
                "const f = async () => await work()\nawait work()",
                "const f = true ? async () => await work() : await work()",
                "const a = `one ${`two ${await work()}`}`",
                "for await (const x of xs) {}")) {
            var ast = new NekoEsmParser(Path.of("a.js"), body).parse();
            assertTrue(ast.topLevelAwait(), body);
            assertTrue(ast.module(), body);
        }
    }

    @Test
    void templateSubstitutionsPreserveOffsetsAndSkipLiteralAndRegexText() {
        String src = "`import('ignored') ${`${import.meta.filename}`} ${import('./a\\x2ejs')} ${/await/.test('x')}`";
        var ast = new NekoEsmParser(Path.of("a.js"), src).parse();
        assertFalse(ast.topLevelAwait());
        assertEquals(List.of("import.meta", "import"), ast.runtimeExpressions().stream()
                .map(item -> src.substring(item.span().start(), item.span().end())).toList());
        assertEquals("./a.js", ast.runtimeExpressions().getLast().specifier());
    }

}
