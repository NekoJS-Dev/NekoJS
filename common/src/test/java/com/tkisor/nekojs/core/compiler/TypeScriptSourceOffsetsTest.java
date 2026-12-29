package com.tkisor.nekojs.core.compiler;

import com.tkisor.nekojs.api.compiler.NekoCompileException;
import com.tkisor.nekojs.core.compiler.ecma.EcmaDialect;

import com.google.gson.JsonParser;
import com.tkisor.nekojs.api.compiler.CompileOptions;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TypeScriptSourceOffsetsTest {
    private static final Path FILE = Path.of("offsets.ts");
    private static final Path TSX = Path.of("offsets.tsx");

    @Test
    void laterInvalidEnumPointsToAuthoredValueRegardlessOfSuffix() {
        for (String lineBreak : new String[]{"\n", "\r\n", "\r"}) {
            String prefix = "enum First { A }" + lineBreak + "enum Second { B = ";
            for (String tail : new String[]{"", " // " + "padding.".repeat(20)}) {
                NekoCompileException error = assertThrows(NekoCompileException.class,
                        () -> EcmaDialect.TYPESCRIPT.compile(FILE, prefix + "1e+ }" + tail, CompileOptions.DEFAULT).code());
                assertPosition(error, 2, 19);
            }
        }
    }

    @Test
    void derivedConstructorLocationSurvivesEarlierStructuralRewrites() {
        String bad = "class C extends B { constructor(public x: number) {} }";
        for (String prefix : new String[]{"enum First { A }", "namespace N { export const v = 1; }",
                "class Prev { constructor(public y: number) {} }"}) {
            NekoCompileException error = assertThrows(NekoCompileException.class,
                    () -> EcmaDialect.TYPESCRIPT.compile(FILE, prefix + "\n" + bad, CompileOptions.DEFAULT).code());
            assertPosition(error, 2, bad.indexOf("{}") + 1);
        }
    }

    @Test
    void tsxDiagnosticAccountsForSameLineJsxAndAutomaticImport() {
        String source = "const el = <p/>; enum E { B = 1e+ }";
        for (var options : List.of(CompileOptions.DEFAULT, CompileOptions.AUTOMATIC_JSX)) {
            NekoCompileException error = assertThrows(NekoCompileException.class,
                    () -> EcmaDialect.TSX.compile(TSX, source, options));
            assertPosition(error, 1, source.indexOf("1e+") + 1);

            for (String decorated : new String[]{"const v = <div/>; @d function foo() {}", "const view = <div/>;\n@d function foo() {}"}) {
                NekoCompileException decorator = assertThrows(NekoCompileException.class,
                        () -> EcmaDialect.TSX.compile(TSX, decorated, options));
                int[] pos = NekoSourceLexerBase.lineColumn(decorated, decorated.indexOf('@'));
                assertPosition(decorator, pos[0], pos[1]);
                assertTrue(decorator.getMessage().contains("at " + pos[0] + ":" + pos[1] + "."), decorator.getMessage());
            }
        }
    }

    @Test
    void untouchedColumnsAndLaterStatementsKeepTheirOriginalLocations() {
        for (String source : new String[]{"const n: number = 1; touch(n);",
                "enum E {\n  A,\n  B\n}\ntouch();",
                "class C { constructor(\n  public x: number\n) {} }\ntouch();",
                "enum A { X } /* 🍊 */ enum B { Y } touch();"}) {
            var emitted = EcmaDialect.TYPESCRIPT.compile(FILE, source, CompileOptions.DEFAULT);
            assertTouch(source, emitted.code(), emitted.sourceMap());
        }
    }

    @Test
    void tsxMapFollowsNamespaceExpansionWithoutMappingSyntheticImport() {
        String source = "namespace N { export const v = 1; }\nconst el = <p/>;\ntouch();";
        for (var options : List.of(CompileOptions.DEFAULT, CompileOptions.AUTOMATIC_JSX)) {
            var emitted = EcmaDialect.TSX.compile(TSX, source, options);
            assertTouch(source, emitted.code(), emitted.sourceMap());
            assertEquals(options.jsxRuntime() == CompileOptions.JsxRuntime.AUTOMATIC,
                    mappings(emitted.sourceMap()).startsWith(";"));
        }
    }

    private static void assertPosition(NekoCompileException error, int line, int column) {
        assertEquals(line, error.line(), error.getMessage());
        assertEquals(column, error.column(), error.getMessage());
    }

    private static String mappings(String map) {
        return JsonParser.parseString(map).getAsJsonObject().get("mappings").getAsString();
    }

    private static void assertTouch(String authored, String generated, String map) {
        assertEquals(authored, JsonParser.parseString(map).getAsJsonObject().getAsJsonArray("sourcesContent")
                .get(0).getAsString());
        int[] actual = NekoSourceLexerBase.lineColumn(generated, generated.indexOf("touch"));
        int[] expected = NekoSourceLexerBase.lineColumn(authored, authored.indexOf("touch"));
        String[] lines = mappings(map).split(";", -1);
        assertTrue(lines.length >= actual[0], map);
        int sourceLine = 0;
        int sourceColumn = 0;
        for (int line = 0; line < actual[0]; line++) {
            int column = 0;
            for (String segment : lines[line].split(",")) {
                if (segment.isEmpty()) continue;
                int[] cursor = {0};
                column += SourceMapVlq.decode(segment, segment.length(), cursor);
                if (cursor[0] == segment.length()) continue;
                SourceMapVlq.decode(segment, segment.length(), cursor);
                sourceLine += SourceMapVlq.decode(segment, segment.length(), cursor);
                sourceColumn += SourceMapVlq.decode(segment, segment.length(), cursor);
                if (line + 1 == actual[0] && column + 1 == actual[1]) {
                    assertEquals(expected[0], sourceLine + 1, map);
                    assertEquals(expected[1], sourceColumn + 1, map);
                    return;
                }
            }
        }
        throw new AssertionError("Missing mapping for touch: " + map);
    }
}
