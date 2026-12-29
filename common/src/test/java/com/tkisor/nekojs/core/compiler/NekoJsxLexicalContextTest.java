package com.tkisor.nekojs.core.compiler;

import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.api.compiler.NekoCompileException;
import com.tkisor.nekojs.api.compiler.ScriptCompileResult;
import com.tkisor.nekojs.core.compiler.ecma.EcmaDialect;
import com.tkisor.nekojs.core.error.SourceMapRegistry;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NekoJsxLexicalContextTest {
    private static final Path FILE = Path.of("expression.jsx");

    private static void assertLowered(String expression, String classic, String automatic) {
        String source = "const view = " + expression + ";";
        for (var options : List.of(CompileOptions.DEFAULT, CompileOptions.AUTOMATIC_JSX)) {
            boolean auto = options.jsxRuntime() == CompileOptions.JsxRuntime.AUTOMATIC;
            String expected = "const view = " + (auto ? automatic : classic) + ";";
            for (String code : new String[] {
                    EcmaDialect.JSX.compile(FILE, source, options).code(),
                    EcmaDialect.TSX.compile(Path.of("expression.tsx"), source, options).code() }) {
                assertEquals(expected, auto ? code.substring(code.indexOf('\n') + 1) : code);
            }
        }
    }

    @Test
    void textDoesNotAbsorbTheFollowingElement() {
        assertLowered("<>a<b/>c</>",
                "globalThis.__nekoJsxFragment('a', globalThis.__nekoJsxFactory('b', null), 'c')",
                "jsxs(Fragment, {children: ['a', jsx('b', null), 'c']})");
        assertLowered("<p>你好 &amp; <b>world</b>!{/* comment */}</p>",
                "globalThis.__nekoJsxFactory('p', null, '你好 & ', globalThis.__nekoJsxFactory('b', null, 'world'), '!')",
                "jsxs('p', {children: ['你好 & ', jsx('b', {children: 'world'}), '!']})");
    }

    @Test
    void jsxTextInsideAnExpressionIsNotJavascriptTrivia() {
        assertLowered("<Box>{<b>it's fine</b>}</Box>",
                "globalThis.__nekoJsxFactory(Box, null, (globalThis.__nekoJsxFactory('b', null, 'it\\'s fine')))",
                "jsx(Box, {children: (jsx('b', {children: 'it\\'s fine'}))})");
    }

    @Test
    void templateBodiesStayLiteralButInterpolationsCanContainJsx() {
        assertLowered("`<i/> \\j \\u0061 \\${<Raw/>} ${<Icon/>} ${`${<b/>}`}`",
                "`<i/> \\j \\u0061 \\${<Raw/>} ${globalThis.__nekoJsxFactory(Icon, null)} ${`${globalThis.__nekoJsxFactory('b', null)}`}`",
                "`<i/> \\j \\u0061 \\${<Raw/>} ${jsx(Icon, null)} ${`${jsx('b', null)}`}`");
        String plain = "const label = `<p/> ${10 / 2} ${/[}]/.test('}')} \\${<i/>}`;";
        assertEquals(plain, EcmaDialect.JSX.compile(FILE, plain,
                CompileOptions.AUTOMATIC_JSX).code());
    }

    @Test
    void jsxValuesAreNotRegexPrefixesAndShiftsAreNotTags() {
        assertLowered("<p>{obj.default / 2}</p>",
                "globalThis.__nekoJsxFactory('p', null, (obj.default / 2))",
                "jsx('p', {children: (obj.default / 2)})");
        assertLowered("<Box>{<Icon/> / 2}{n << bits}</Box>",
                "globalThis.__nekoJsxFactory(Box, null, (globalThis.__nekoJsxFactory(Icon, null) / 2), (n << bits))",
                "jsxs(Box, {children: [(jsx(Icon, null) / 2), (n << bits)]})");
    }

    @Test
    void quotedAttributesTreatBackslashesAsText() {
        assertLowered("<Box attr=\"C:\\\"/>",
                "globalThis.__nekoJsxFactory(Box, {attr: 'C:\\\\'})",
                "jsx(Box, {attr: 'C:\\\\'})");
    }

    @Test
    void generatedHelpersDoNotShadowOrCaptureUserBindings() {
        String source = "const jsx = 1, jsx$1 = 2, Fragment = 3; function draw(jsxs) { return <><Icon key/>{jsx}</>; }";
        for (String out : new String[] {
                EcmaDialect.JSX.compile(FILE, source, CompileOptions.AUTOMATIC_JSX).code(),
                EcmaDialect.TSX.compile(Path.of("helpers.tsx"), source,
                        CompileOptions.AUTOMATIC_JSX).code() }) {
            assertTrue(out.contains("import { jsx as jsx$2, jsxs as jsxs$1, Fragment as Fragment$1 }"), out);
            assertTrue(out.contains("jsxs$1(Fragment$1, {children: [jsx$2(Icon, null, true), (jsx)]})"), out);
        }
    }

    @Test
    void spreadExpressionRetainsTheEndOfALineComment() {
        assertLowered("<Panel {...base // note\n} enabled/>",
                "globalThis.__nekoJsxFactory(Panel, {...base // note\n, enabled: true})",
                "jsx(Panel, {...base // note\n, enabled: true})");
    }

    @Test
    void spreadChildrenNeedAnArgumentListOrAnArray() {
        assertLowered("<Box>{...items}</Box>",
                "globalThis.__nekoJsxFactory(Box, null, ...(items))",
                "jsxs(Box, {children: [...(items)]})");
        assertLowered("<>{...items}{tail}</>",
                "globalThis.__nekoJsxFragment(...(items), (tail))",
                "jsxs(Fragment, {children: [...(items), (tail)]})");
    }

    @Test
    void childElementsCanBeAttributeValues() {
        assertLowered("<My-Widget icon=<Foo.Bar/> />",
                "globalThis.__nekoJsxFactory('My-Widget', {icon: globalThis.__nekoJsxFactory(Foo.Bar, null)})",
                "jsx('My-Widget', {icon: jsx(Foo.Bar, null)})");
    }

    @Test
    void missingExpressionsAndDuplicateAttributesAreRejected() {
        for (String source : new String[] {
                "<Box label={/* empty */}/>", "<Box {.../* empty */}/>", "<Box>{...}</Box>",
                "<Box a='one' a='two'/>", "<Box key={a} key={b}/>" }) {
            for (var options : List.of(CompileOptions.DEFAULT, CompileOptions.AUTOMATIC_JSX)) {
                assertThrows(NekoCompileException.class, () -> EcmaDialect.JSX.compile(FILE, source, options), source);
            }
        }
    }

    @Test
    void nestedTagsReportTheOriginalPosition() {
        String source = "const value = (\n  <Box\n    icon={\n      <Icon></Wrong>\n    }/>);";
        NekoCompileException error = assertThrows(NekoCompileException.class,
                () -> EcmaDialect.JSX.compile(FILE, source, CompileOptions.DEFAULT));
        assertEquals(4, error.line());
        assertEquals(13, error.column());
    }

    @Test
    void genericArrowsWithTupleReturnTypesAreNotElements() {
        String source = "const pair = <T,>(x:T): [T, T] => [x,x];";
        String out = EcmaDialect.TSX.compile(Path.of("pair.tsx"), source,
                CompileOptions.AUTOMATIC_JSX).code();
        assertEquals("constpair=(x)=>[x,x];", out.replaceAll("\\s+", ""));
    }

    @Test
    void genericComponentCanAcceptAFunctionType() {
        String out = EcmaDialect.TSX.compile(Path.of("component.tsx"),
                "const view = <View<() => number> value={cb} />;", CompileOptions.DEFAULT).code();
        assertTrue(out.contains("__nekoJsxFactory(View, {value: (cb)})"), out);
        assertFalse(out.contains("=>"), out);
    }

    @Test
    void addingChildrenDoesNotDiscardAttributeMappings() {
        String source = """
                const view = <Panel
                  title={
                    formatTitle()
                  }
                  {...makeProps(
                    <Icon/>
                  )}
                >child</Panel>;
                """;
        for (var options : List.of(CompileOptions.DEFAULT, CompileOptions.AUTOMATIC_JSX)) {
            ScriptCompileResult result = EcmaDialect.JSX.compile(FILE, source, options);
            SourceMapRegistry registry = new SourceMapRegistry(Path.of("."));
            registry.register(FILE.toString(), result.sourceMap());
            assertMappedLine(result, registry, "formatTitle", 3);
            assertMappedLine(result, registry, "Icon", 6);
        }
    }

    private static void assertMappedLine(ScriptCompileResult result, SourceMapRegistry registry,
                                         String token, int expectedLine) {
        String code = result.code();
        int index = code.indexOf(token);
        assertTrue(index >= 0, code);
        int line = 1 + (int) code.substring(0, index).chars().filter(c -> c == '\n').count();
        int column = index - code.lastIndexOf('\n', index);
        assertEquals(expectedLine, registry.getMappedPosition(FILE.toString(), line, column).line, code);
    }
}
