package com.tkisor.nekojs.core.compiler;

import com.tkisor.nekojs.core.compiler.ecma.EcmaDialect;

import com.google.gson.JsonParser;
import com.tkisor.nekojs.api.compiler.ScriptCompileResult;
import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.core.error.SourceMapRegistry;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Checks JSX and TSX lowering for the classic and automatic runtimes.
class JsxFrontendTest {

    private static String compile(String src) {
        return EcmaDialect.JSX.compile(Path.of("test.jsx"), src, CompileOptions.DEFAULT).code();
    }

    @Test
    void jsxDirectivesAcceptNamesAndIgnoreEmbeddedComments() {
        String result = compile("// /** @jsx discard */\nconst x = <row/>");
        assertTrue(result.contains("globalThis.__nekoJsxFactory('row'"));
        org.junit.jupiter.api.Assertions.assertThrows(com.tkisor.nekojs.api.compiler.NekoCompileException.class,
                () -> compile("/* @jsx call() */ const x = <row/>"));
    }

    @Test
    void lowersBasicElementToFactoryCall() {
        String out = compile("const el = <div class=\"x\">hi</div>");
        assertTrue(out.contains("globalThis.__nekoJsxFactory("), "须 lowering 成 factory 调用: " + out);
        assertTrue(out.contains("'div'"), "小写标签须作字符串: " + out);
        assertTrue(out.contains("class: "), "属性键须保留: " + out);
        assertTrue(out.contains("hi"), "文本子节点须保留: " + out);
    }

    @Test
    void lowersSelfClosingAndFragment() {
        String out1 = compile("const a = <br/>");
        assertTrue(out1.contains("globalThis.__nekoJsxFactory(") && out1.contains("'br'"), "自闭合须正常: " + out1);
        String out2 = compile("const f = <>a<b/>c</>");
        assertTrue(out2.contains("globalThis.__nekoJsxFragment("), "fragment 须用 fragment factory: " + out2);
    }

    @Test
    void decodesHtmlEntitiesInText() {
        String out = compile("const el = <p>A &amp; B &lt; C &gt; D</p>");
        assertTrue(out.contains("A & B"), "&amp; 须解码为 &: " + out);
        assertTrue(out.contains("B < C"), "&lt; 须解码为 <: " + out);
        assertTrue(out.contains("C > D"), "&gt; 须解码为 >: " + out);
        assertFalse(out.contains("&amp;"), "不应残留 &amp;: " + out);
        assertFalse(out.contains("&lt;"), "不应残留 &lt;: " + out);
    }

    @Test
    void decodesNumericAndQuoteEntities() {
        String out = compile("const el = <p>it&#39;s &quot;ok&quot;</p>");
        // Escape decoded apostrophes inside single-quoted JavaScript strings.
        assertFalse(out.contains("&#39;"), "&#39; 须解码（不再残留实体）: " + out);
        assertTrue(out.contains("\\'s "), "&#39; 解码为 '（字符串内转义为 \\') : " + out);
        assertTrue(out.contains("\"ok\""), "&quot; 须解码为 \": " + out);
    }

    @Test
    void decodesEntitiesInStringAttributeValues() {
        String out = compile("const el = <a title=\"A &amp; B\"/>");
        assertFalse(out.contains("&amp;"), "&amp; 须解码为 &: " + out);
        assertTrue(out.contains("'A & B'"), "解码后的值须以转义后的 JS 字符串字面量出现: " + out);
    }

    @Test
    void multiLineStringAttributeProducesValidJsLiteral() {
        // A literal newline would break the emitted JavaScript string.
        String out = compile("const el = <a title=\"line1\nline2\"/>");
        assertTrue(out.contains("line1\\nline2"), "换行须转义: " + out);
        CompilerExecutionAssertions.parse(out);
    }

    @Test
    void keepsSingleSpaceBetweenElementsOnSameLine() {
        // React rule: a space between elements on the same line is real content.
        String out = compile("const el = <p><b>Hi</b> <i>There</i></p>");
        assertTrue(out.contains(", ' ', "), "元素间单空格须保留为文本子节点: " + out);
    }

    @Test
    void removesWhitespaceRunsThatSpanNewlines() {
        // Strip indentation next to tags but keep one space between lines of text.
        String out = compile("const el = <p>\n  hello\n  world\n</p>");
        assertTrue(out.contains("'hello world'"), "行间换行折叠为单空格: " + out);
    }

    @Test
    void automaticRuntimePassesKeyAsThirdArgument() {
        String out = EcmaDialect.JSX.compile(Path.of("key.jsx"),
                "const a = <Item key={id}/>;\nconst b = <List key=\"k\">{a}{a}</List>",
                CompileOptions.AUTOMATIC_JSX).code();
        assertTrue(out.contains("jsx(Item, null, (id))"), "key 表达式须作为第三实参: " + out);
        assertTrue(out.contains("jsxs(List, {children: [(a), (a)]}, 'k')"), "字符串 key 须解码并作为第三实参: " + out);
        assertFalse(out.contains("key: id"), "key 不得留在 props: " + out);
    }

    @Test
    void automaticRuntimeKeepsKeyInPropsForClassic() {
        String out = EcmaDialect.JSX.compile(Path.of("key-classic.jsx"), "const a = <Item key={id}/>", CompileOptions.DEFAULT).code();
        assertTrue(out.contains("key: (id)"), "classic runtime 的 key 留在 props: " + out);
    }

    @Test
    void preservesNamespaceTagNames() {
        String out = compile("const el = <svg:rect xlink:href=\"#shape\"/>");
        assertTrue(out.contains("'svg:rect'"), "命名空间标签须作字符串字面量: " + out);
        assertTrue(out.contains("'xlink:href': '#shape'"), "命名空间属性须使用合法属性键（转义字面量）: " + out);

        String componentOut = compile("const el = <Foo.Bar/>");
        assertTrue(componentOut.contains("__nekoJsxFactory(Foo.Bar, null)"),
            "成员组件表达式仍须作为表达式透传: " + componentOut);
    }

    @Test
    void preservesGenericComponentSyntaxInTsx() {
        // Type erasure must remove the type argument without losing the component reference.
        String src = "const el = <Foo<number>/>";
        String out = EcmaDialect.TSX.compile(Path.of("test.tsx"), src, CompileOptions.DEFAULT).code();
        assertTrue(out.contains("Foo"), "组件名 Foo 须保留: " + out);
        assertFalse(out.contains("<number>"), "泛型 <number> 须被 TS 擦除: " + out);
    }

    @Test
    void expressionChildrenAndSpreadAttributes() {
        String out = compile("const el = <ul {...{class: 'x'}}>{items.map(i => <li>{i}</li>)}</ul>");
        assertTrue(out.contains("...{class: 'x'}"), "spread 属性须保留: " + out);
        assertTrue(out.contains("items.map"), "表达式子节点须保留: " + out);
    }

    @Test
    void tsxGenericComponentWithObjectTypePassesComponentValueToFactory() {
        String source = "const Foo = () => 'component'; const value = <Foo<{x: number}>/>; globalThis.result = value";
        String out = EcmaDialect.TSX.compile(Path.of("generic-component.tsx"), source, CompileOptions.DEFAULT).code();
        String runtime = "globalThis.__nekoJsxFactory = (type, props) => typeof type;\n";

        try (CompilerExecutionAssertions.Evaluation evaluation =
                 CompilerExecutionAssertions.eval(runtime + out + "\nglobalThis.result")) {
            assertEquals("function", evaluation.value().asString(),
                "generic component must reach factory as Foo value, not a string: " + out);
        }
    }

    @Test
    void tsxGenericArrowsAreNotParsedAsJsx() {
        String[] sources = {
            "const id = <T>(x: T): T => x; globalThis.result = id(1)",
            "const id = <T,>(x: T) => x; globalThis.result = id(1)"
        };
        for (String source : sources) {
            String out = EcmaDialect.TSX.compile(Path.of("generic-arrow.tsx"), source, CompileOptions.DEFAULT).code();
            try (CompilerExecutionAssertions.Evaluation evaluation = CompilerExecutionAssertions.eval(out + "\nglobalThis.result")) {
                assertEquals(1, evaluation.value().asInt(), "generic arrow must compile as TypeScript, not JSX: " + out);
            }
        }
    }

    @Test
    void expressionChildRegexCharacterClassesDoNotCloseJsxBrace() {
        String[] sources = {
            "globalThis.result = <div>{/[}]/.test('}')}</div>",
            "globalThis.result = <div>{/}/.test('}')}</div>"
        };
        for (String source : sources) {
            String out = compile(source);
            assertTrue(out.contains("/"),
                "regex expression child must retain its closing brace in compiled output: " + out);
            assertTrue(out.contains(".test("),
                "regex .test() call must survive JSX lowering: " + out);
        }
    }

    @Test
    void expressionChildRegexAfterControlParenDoesNotCloseJsxBrace() {
        String source = "globalThis.result = <div>{(() => { if (true) /}/.test('}'); return true; })()}</div>";
        String out = compile(source);
        assertTrue(out.contains("/}/"),
            "regex following control-condition parenthesis must retain its closing brace in compiled output: " + out);
    }

    @Test
    void expressionChildRegexAfterControlKeywordCommentDoesNotCloseJsxBrace() {
        String source = "globalThis.result = <div>{(() => { if /*comment*/ (true) /}/.test('}'); return true; })()}</div>";
        String out = compile(source);
        assertTrue(out.contains("/}/"),
            "regex following commented control keyword must retain its closing brace in compiled output: " + out);
    }

    @Test
    void expressionChildDivisionAndNestedJsxClosingRemainIntact() {
        String division = compile("globalThis.result = <div>{10 / 2}</div>");
        String nested = compile("globalThis.result = <div>{<span>{10 / 2}</span>}</div>");
        String runtime = "globalThis.__nekoJsxFactory = (type, props, child) => child;\n";

        try (CompilerExecutionAssertions.Evaluation evaluation =
                 CompilerExecutionAssertions.eval(runtime + division + "\nglobalThis.result")) {
            assertEquals(5, evaluation.value().asInt(),
                "division must not be classified as a regex: " + division);
        }
        assertTrue(nested.contains("__nekoJsxFactory('span'"),
            "nested JSX must still lower and consume its closing tag: " + nested);
    }

    @Test
    void automaticRuntimeImportLeavesGeneratedLineZeroUnmappedAndShiftsOriginalMappings() {
        String automaticMap = EcmaDialect.JSX.compile(Path.of("automatic.jsx"), "const el = <div/>",
                CompileOptions.AUTOMATIC_JSX).sourceMap();
        String classicMap = EcmaDialect.JSX.compile(Path.of("classic.jsx"), "const el = <div/>", CompileOptions.DEFAULT).sourceMap();

        String[] automaticLines = JsonParser.parseString(automaticMap).getAsJsonObject()
            .get("mappings").getAsString().split(";", -1);
        assertEquals("", automaticLines[0],
            "runtime import line must have no original-source mapping: " + automaticMap);
        assertFalse(automaticLines[1].isEmpty(),
            "first original-source mapping must start after the injected import: " + automaticMap);

        String[] classicLines = JsonParser.parseString(classicMap).getAsJsonObject()
            .get("mappings").getAsString().split(";", -1);
        assertFalse(classicLines[0].isEmpty(),
            "classic output must keep its first original-source mapping on generated line zero: " + classicMap);
    }

    @Test
    void automaticRuntimeImportsOnceForNestedTransformAndNotForNonJsxSource() {
        String nested = EcmaDialect.JSX.compile(
                Path.of("nested.jsx"), "const el = <div>{<span/>}</div>",
                CompileOptions.AUTOMATIC_JSX).code();
        assertEquals(1, nested.split("from 'nekojs/jsx-runtime'", -1).length - 1,
            "nested JSX lowering must emit only the outer runtime import: " + nested);

        String nonJsx = EcmaDialect.JSX.compile(Path.of("plain.jsx"), "const value = 1;",
                CompileOptions.AUTOMATIC_JSX).code();
        assertFalse(nonJsx.contains("nekojs/jsx-runtime"),
            "automatic runtime must not inject an import when no JSX was lowered: " + nonJsx);
    }

    @Test
    void automaticRuntimeEmitsJsxCallAndImport() {
        String src = "const el = <div class=\"x\">hi</div>";
        String out = EcmaDialect.JSX.compile(Path.of("test.jsx"), src,
                CompileOptions.AUTOMATIC_JSX).code();
        assertTrue(out.contains("import { jsx"), "自动 runtime 须注入 jsx import: " + out);
        assertTrue(out.contains("from 'nekojs/jsx-runtime'"), "须从 nekojs/jsx-runtime 导入: " + out);
        assertTrue(out.contains("jsx("), "须用 jsx() 调用而非 __nekoJsxFactory: " + out);
        assertFalse(out.contains("__nekoJsxFactory"), "自动 runtime 不应再用 classic factory: " + out);
    }

    @Test
    void automaticRuntimeFragmentUsesFragmentImport() {
        String out = EcmaDialect.JSX.compile(Path.of("test.jsx"), "const f = <>x</>",
                CompileOptions.AUTOMATIC_JSX).code();
        assertTrue(out.contains("import {"), "须有 import: " + out);
        assertTrue(out.contains("Fragment"), "Fragment 须在 import 中: " + out);
        assertTrue(out.contains("jsx(Fragment,"), "fragment 须把 Fragment 作为 type 传给 jsx: " + out);
        assertFalse(out.contains("Fragment("), "Fragment 不能当函数调用: " + out);
    }

    @Test
    void classicRuntimeRemainsDefault() {
        String out = compile("const el = <div/>");
        assertTrue(out.contains("__nekoJsxFactory("), "默认仍是 classic runtime: " + out);
        assertFalse(out.contains("import { jsx"), "默认不应注入 jsx import: " + out);
    }

    @Test
    void namespaceTagExecutesWithStringType() {
        String out = compile("globalThis.result = <svg:rect/>");
        String runtime = "globalThis.__nekoJsxFactory = (type, props) => ({ type, props });\n";

        try (CompilerExecutionAssertions.Evaluation evaluation =
                 CompilerExecutionAssertions.eval(runtime + out + "\nglobalThis.result")) {
            assertEquals("svg:rect", evaluation.value().getMember("type").asString(),
                "namespace JSX tag must reach the factory as a string: " + out);
        }
    }

    @Test
    void automaticRuntimeSingleChildUsesPropsChildren() {
        assertAutomaticTree(
            "globalThis.result = <div>one</div>",
            "{\"kind\":\"jsx\",\"type\":\"div\",\"children\":\"one\"}"
        );
    }

    @Test
    void automaticRuntimeMultipleChildrenUsesJsxsAndPropsChildrenArray() {
        assertAutomaticTree(
            "globalThis.result = <div><span/>two</div>",
            "{\"kind\":\"jsxs\",\"type\":\"div\",\"children\":[{\"kind\":\"jsx\",\"type\":\"span\",\"children\":null},\"two\"]}"
        );
    }

    @Test
    void automaticRuntimeFragmentUsesFragmentTypeAndPropsChildren() {
        assertAutomaticTree(
            "globalThis.result = <><span/>two</>",
            "{\"kind\":\"jsxs\",\"type\":\"Fragment\",\"children\":[{\"kind\":\"jsx\",\"type\":\"span\",\"children\":null},\"two\"]}"
        );
    }

    private static void assertAutomaticTree(String source, String expectedJson) {
        String out = EcmaDialect.JSX.compile(Path.of("test.jsx"), source,
                CompileOptions.AUTOMATIC_JSX).code();
        String runtime = """
            const Fragment = Symbol('Fragment');
            const node = (kind, type, props) => ({
              kind,
              type: type === Fragment ? 'Fragment' : type,
              children: props?.children ?? null
            });
            const jsx = (type, props) => node('jsx', type, props);
            const jsxs = (type, props) => node('jsxs', type, props);
            """;

        try (CompilerExecutionAssertions.Evaluation evaluation =
                 CompilerExecutionAssertions.evalAutomatic(out + "\nJSON.stringify(globalThis.result)", runtime)) {
            assertEquals(expectedJson, evaluation.value().asString(), "automatic runtime tree: " + out);
        }
    }

    @Test
    void nestedJsxExpressionsAndKeyAttributesPreserveExactSourceMapLines() {
        String source = """
                const view = (
                  <section
                    key={
                      computeKey(
                        item.id
                      )
                    }
                    title={
                      formatTitle(
                        <span>
                          {innerValue}
                        </span>
                      )
                    }
                  >
                    {items.map(x => (
                      <article key={x.id}>
                        {x.label}
                      </article>
                    ))}
                  </section>
                );
                const solo = (
                  <input
                    title={
                      soloTitle(
                        <em>{soloInner}</em>
                      )
                    }
                  />
                );
                """;
        for (var options : List.of(CompileOptions.DEFAULT, CompileOptions.AUTOMATIC_JSX)) {
            var compiled = EcmaDialect.JSX.compile(Path.of("nested-map.jsx"), source, options);
            SourceMapRegistry registry = new SourceMapRegistry(Path.of("."));
            registry.register("nested-map.jsx", compiled.sourceMap());

            assertMappedTokenLine(registry, "nested-map.jsx", compiled.code(), "computeKey", 4);
            assertMappedTokenLine(registry, "nested-map.jsx", compiled.code(), "item.id", 5);
            if (options.jsxRuntime() == CompileOptions.JsxRuntime.CLASSIC) {
                assertMappedTokenLine(registry, "nested-map.jsx", compiled.code(), "formatTitle", 9);
                assertMappedTokenLine(registry, "nested-map.jsx", compiled.code(), "innerValue", 11);
            }
            assertMappedTokenLine(registry, "nested-map.jsx", compiled.code(), "x.label", 18);
            assertMappedTokenLine(registry, "nested-map.jsx", compiled.code(), "soloTitle", 26);
            assertMappedTokenLine(registry, "nested-map.jsx", compiled.code(), "soloInner", 27);
        }
    }

    @Test
    void largeMultilineJsxCompilesWithoutQuadraticSourceMapDegradation() {
        StringBuilder source = new StringBuilder();
        source.append("const list = (\n  <ul>\n");
        for (int i = 0; i < 2_000; i++) {
            source.append("    <li key={item").append(i).append("} data-i={").append(i).append("}>")
                    .append("{render(").append(i).append(")}")
                    .append("</li>\n");
        }
        source.append("  </ul>\n);\n");

        ScriptCompileResult result = assertTimeoutPreemptively(Duration.ofSeconds(5),
                () -> EcmaDialect.JSX.compile(Path.of("large-list.jsx"), source.toString(),
                        CompileOptions.AUTOMATIC_JSX));
        assertTrue(result.code().contains("jsxs('ul'"), "large list must lower to jsxs call");
        assertTrue(result.sourceMap() != null && !result.sourceMap().isEmpty(), "source map must be produced");
    }

    private static void assertMappedTokenLine(SourceMapRegistry registry, String key, String generatedCode,
                                              String token, int expectedOriginalLine) {
        int idx = generatedCode.indexOf(token);
        assertTrue(idx >= 0, "generated code must contain token '" + token + "':\n" + generatedCode);
        int genLine = 1;
        int genCol = 1;
        for (int i = 0; i < idx; i++) {
            if (generatedCode.charAt(i) == '\n') {
                genLine++;
                genCol = 1;
            } else {
                genCol++;
            }
        }
        SourceMapRegistry.OriginalPosition pos = registry.getMappedPosition(key, genLine, genCol);
        assertEquals(expectedOriginalLine, pos.line,
                "token '" + token + "' at generated " + genLine + ":" + genCol + " must map to original line "
                        + expectedOriginalLine);
    }
}
