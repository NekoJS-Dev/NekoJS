package com.tkisor.nekojs.core.compiler;

import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.api.compiler.NekoCompileException;
import com.tkisor.nekojs.core.compiler.python.PythonToJsCompiler;

import com.google.gson.JsonParser;
import com.tkisor.nekojs.core.compiler.source.SourceText;
import com.tkisor.nekojs.core.error.SourceMapRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PythonSourceBoundaryTest {
    private final Path file = Path.of("boundary.py");

    @ParameterizedTest
    @ValueSource(strings = {"\n", "\r\n", "\r"})
    void physicalLinesPreserveStatementsAndAuthoredSource(String nl) throws Exception {
        String source = String.join(nl, "a = 1 # inline", "# comment", "b = \\", "    2", "c = '''C", "D'''", "d = 4");
        var result = PythonToJsCompiler.compile(file, source, CompileOptions.DEFAULT);
        assertTrue(result.code().contains("b = 2;"), result.code());
        assertTrue(result.code().contains("\"C\\nD\""), result.code());
        assertEquals(List.of(1, 3, 5, 7), originalLines(result.sourceMap()));
        var map = JsonParser.parseString(result.sourceMap()).getAsJsonObject();
        assertEquals(source, map.getAsJsonArray("sourcesContent").get(0).getAsString());
        errorAt("if True" + nl + "    pass", 1, 8);
        errorAt("a = 1 # inline" + nl + "b = ?", 2, 5);
        errorAt("s = f'''prefix" + nl + "  {?}'''", 2, 4);
    }

    @Test
    void inlineSuitesAndSemicolonStatementsMapToTheirOwnFirstToken() throws Exception {
        String source = "def f(x): return x\nif True: a = 1; b = 2\nx = (\n    1\n); y = 2\n";
        assertEquals(List.of(1, 1, 2, 2, 2, 3, 5), originalLines(PythonToJsCompiler.compile(file, source, CompileOptions.DEFAULT).sourceMap()));
    }

    private static List<Integer> originalLines(String sourceMap) {
        String mappings = JsonParser.parseString(sourceMap).getAsJsonObject().get("mappings").getAsString();
        List<Integer> lines = new ArrayList<>();
        int line = 1;
        int[] fields = new int[5];
        for (String generatedLine : mappings.split(";")) {
            boolean first = true;
            for (String segment : generatedLine.split(",")) {
                if (segment.isEmpty()) continue;
                assertTrue(SourceMapVlq.decodeSegment(segment, 0, segment.length(), fields) >= 4, segment);
                line += fields[2];
                if (first) lines.add(line);
                first = false;
            }
        }
        return lines;
    }

    @Test
    void interpolationConsumesTupleAndRetainsFormatBoundaries() throws Exception {
        String pair = PythonToJsCompiler.compile(file, "s = f'{one(), two()}'", CompileOptions.DEFAULT).code();
        assertTrue(pair.contains("[one(), two()]"), pair);
        assertEquals(PythonToJsCompiler.compile(file, "s = f'{(one(), two())}'", CompileOptions.DEFAULT).code(), pair);
        String formatted = PythonToJsCompiler.compile(file, "s = f'{{ok}} {a != b} {value!r:05}'", CompileOptions.DEFAULT).code();
        assertTrue(formatted.contains("{ok} "), formatted);
        assertTrue(formatted.contains("!__nekoEqual(a, b)"), formatted);
        assertTrue(formatted.contains("__nekoFmt(value, \"05\", \"r\", null)"), formatted);
        String commented = PythonToJsCompiler.compile(file, "s = f'''{one() # } ignored\n}'''", CompileOptions.DEFAULT).code();
        assertTrue(commented.contains("one()"), commented);
        assertFalse(commented.contains("ignored"), commented);
    }

    @Test
    void trailingTokensAndUnsupportedFieldsReportTheAuthoredColumn() {
        errorAt("s = f'{a b}'", 1, 10);
        errorAt("s = f'{v!x}'", 1, 10);
        errorAt("s = f'oops }'", 1, 12);
        errorAt("s = f'{v=}'", 1, 9);
        errorAt("s = f'{v:{width}}'", 1, 10);
        errorAt("s = f'{   ?}'", 1, 11);
        errorAt("s = f'''{?}'''", 1, 10);
    }

    @Test
    void decodedEscapesCannotMoveInterpolationDiagnostics() {
        for (String prefix : List.of("\\n", "\\U0001F34A", "\\u0041", "\\x7b", "🍊\\t", "\\\\", "\\123")) {
            String input = "s = f'" + prefix + "{bad ?}'";
            errorAt(input, 1, input.indexOf('?') + 1);
        }
        errorAt("s = f'one\\\r\ntwo {invalid ?}'", 2, 14);
        errorAt("s = f'''one\\n\r\ntwo {invalid ?}'''", 2, 14);
    }

    @Test
    void nestedLiteralEscapesAreDecodedOnlyByTheNestedLexer() throws Exception {
        CompilerSemanticsTest.python("values = {'x': 'yes'}\nresult = f\"{values[\"x\"]}:{len('\\n')}\"",
                "\"yes:1\"");
    }

    @Test
    void nestedCallsAndOperatorsRetainDistinctPhysicalOrigins() throws Exception {
        String source = "x = (\r\n    foo(7) +\r\n    bar(6 / 2))\r\ns = f'🍊\\t{foo(5 / 1)}'";
        var artifact = PythonToJsCompiler.compile(file, source, CompileOptions.DEFAULT);
        var generated = new SourceText(file, artifact.code(), false);
        var original = new SourceText(file, source, true);
        var positions = new SourceMapRegistry(Path.of(".")).artifactPositions(file, artifact.sourceMap());
        for (String[] marker : List.of(new String[]{"foo(7)", "foo(7)"}, new String[]{"bar(", "bar("},
                new String[]{"__nekoAdd(", "+"}, new String[]{"__nekoDiv(6", "/ 2"},
                new String[]{"__nekoDiv(5", "/ 1"})) {
            var at = generated.at(artifact.code().lastIndexOf(marker[0]));
            var expected = original.at(source.lastIndexOf(marker[1]));
            var found = positions.map(at.line() + 1, at.column() + 1);
            assertEquals(expected.line() + 1, found.line, marker[0]);
            assertEquals(expected.column() + 1, found.column, marker[0]);
        }
        errorAt("x = (\n    1 + func(a=2)\n)", 2, 9);
    }

    @Test
    void bindingDiagnosticsPointAtThePhysicalNameEvenAcrossStatementAndStringBoundaries() {
        errorAt("import food; food = 1", 1, 14);
        errorAt("import food\r\nfrom shop import (\r\n    item as food,\r\n)", 3, 13);
        errorAt("from __future__ import annotations\nvalue = (\n    annotations\n)", 3, 5);
        String template = "value = f'\\t🍊 {annotations}'";
        errorAt("from __future__ import annotations\n" + template, 2, template.indexOf("annotations") + 1);
    }

    private void errorAt(String source, int line, int column) {
        var failure = assertThrows(IllegalArgumentException.class, () -> PythonToJsCompiler.compile(file, source, CompileOptions.DEFAULT).code(), source);
        assertTrue(failure.getMessage().contains("boundary.py"), failure::getMessage);
        var error = assertInstanceOf(NekoCompileException.class, failure.getCause());
        assertEquals(line, error.line(), failure::getMessage);
        assertEquals(column, error.column(), failure::getMessage);
    }
}
