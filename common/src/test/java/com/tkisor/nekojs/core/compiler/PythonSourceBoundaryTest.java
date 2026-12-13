package com.tkisor.nekojs.core.compiler;

import com.google.gson.JsonParser;
import com.tkisor.nekojs.core.compiler.python.PythonToJsCompiler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PythonSourceBoundaryTest {
    private final PythonToJsCompiler compiler = new PythonToJsCompiler();
    private final Path file = Path.of("boundary.py");

    @ParameterizedTest
    @ValueSource(strings = {"\n", "\r\n", "\r"})
    void physicalLinesPreserveStatementsAndAuthoredSource(String nl) throws Exception {
        String source = String.join(nl, "a = 1 # inline", "# comment", "b = \\", "    2", "c = '''C", "D'''", "d = 4");
        var result = compiler.compileDetailed(file, source);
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
        assertEquals(List.of(1, 1, 2, 2, 2, 3, 5), originalLines(compiler.compileDetailed(file, source).sourceMap()));
    }

    private static List<Integer> originalLines(String sourceMap) {
        String mappings = JsonParser.parseString(sourceMap).getAsJsonObject().get("mappings").getAsString();
        List<Integer> lines = new ArrayList<>();
        int line = 1;
        int[] fields = new int[5];
        for (String segment : mappings.split("[;,]")) {
            if (segment.isEmpty()) continue;
            assertTrue(SourceMapVlq.decodeSegment(segment, 0, segment.length(), fields) >= 4, segment);
            line += fields[2];
            lines.add(line);
        }
        return lines;
    }

    @Test
    void interpolationConsumesTupleAndRetainsFormatBoundaries() throws Exception {
        String pair = compiler.compile(file, "s = f'{one(), two()}'");
        assertTrue(pair.contains("[one(), two()]"), pair);
        assertEquals(compiler.compile(file, "s = f'{(one(), two())}'"), pair);
        String formatted = compiler.compile(file, "s = f'{{ok}} {a != b} {value!r:05}'");
        assertTrue(formatted.contains("{ok} "), formatted);
        assertTrue(formatted.contains("a !== b"), formatted);
        assertTrue(formatted.contains("__nekoFmt(value, \"05\", \"r\")"), formatted);
        String commented = compiler.compile(file, "s = f'''{one() # } ignored\n}'''");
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

    private void errorAt(String source, int line, int column) {
        var failure = assertThrows(IllegalArgumentException.class, () -> compiler.compile(file, source), source);
        assertTrue(failure.getMessage().contains("boundary.py"), failure::getMessage);
        var error = assertInstanceOf(NekoCompileException.class, failure.getCause());
        assertEquals(line, error.line(), failure::getMessage);
        assertEquals(column, error.column(), failure::getMessage);
    }
}
