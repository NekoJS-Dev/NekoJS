package com.tkisor.nekojs.core.compiler;

import com.tkisor.nekojs.core.compiler.ecma.EcmaDialect;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.core.compiler.source.SourceText;
import com.tkisor.nekojs.core.error.SourceMapRegistry;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NekoSourceMapBuilderTest {
    @Test
    void lineMappingsKeepPairsAtColumnZeroAndSupportAuthoredColumns() {
        String map = NekoSourceMapBuilder.fromLineMappings("source.py", "if True:\n    x = 1\ny = 2",
                List.of(new int[]{0, 0}, new int[]{1, 1, 4}, new int[]{2, 2}), 3);
        assertEquals("AAAA;AACI;AACJ", JsonParser.parseString(map).getAsJsonObject().get("mappings").getAsString());
    }

    @Test
    void exactIdentityPreservesTrailingLineAndUtf16Columns() {
        String source = "abc\nxy\n";
        JsonObject map = JsonParser.parseString(
                NekoSourceMapBuilder.identity(Path.of("native.js"), source, source)).getAsJsonObject();
        assertEquals("AAAA,GAAG;AACH,EAAE;AACF",
                map.get("mappings").getAsString());
        assertEquals("A;A", map.get("rangeMappings").getAsString());
        var file = Path.of("native.js");
        var positions = new SourceMapRegistry(Path.of(".")).artifactPositions(file, map.toString());
        assertEquals(3, positions.map(3, 1).line);
        assertEquals(1, positions.map(3, 1).column);
        String utf16 = "😀\r\nx\n";
        JsonObject utf16Map = JsonParser.parseString(
                NekoSourceMapBuilder.identity(Path.of("unicode.js"), utf16, utf16)).getAsJsonObject();
        assertEquals("AAAA,GAAG;AACH,CAAC;AACD",
                utf16Map.get("mappings").getAsString());
    }

    @Test
    void exactNativeIdentityHandlesLargeMultilineSourceWithoutRepeatedPrefixScans() {
        String source = "value++;\n".repeat(50000);
        String map = assertTimeoutPreemptively(Duration.ofSeconds(10),
                () -> NekoSourceMapBuilder.identity(Path.of("native-large.js"), source, source));
        JsonObject parsed = JsonParser.parseString(map).getAsJsonObject();
        assertEquals("native-large.js", parsed.get("file").getAsString());
        assertEquals(source, parsed.getAsJsonArray("sourcesContent").get(0).getAsString());
        assertEquals(50001, parsed.get("mappings").getAsString().split(";", -1).length);
        assertEquals("AAAA,QAAQ",
                parsed.get("mappings").getAsString().split(";", 2)[0]);
    }

    @Test
    void nativeIdentityUsesBoundedSegmentsAndMapsEveryUtf16Column() {
        String source = "🍊".repeat(50_000);
        var file = Path.of("min.js");
        String map = NekoSourceMapBuilder.identity(file, source, source);
        var root = JsonParser.parseString(map).getAsJsonObject();
        assertTrue(root.get("mappings").getAsString().length() < 32);
        assertEquals("A", root.get("rangeMappings").getAsString());
        assertTrue(map.length() < source.length() + 256);
        var positions = new SourceMapRegistry(Path.of(".")).artifactPositions(file, map);
        for (int column = 1; column <= source.length() + 1; column++) {
            assertEquals(column, positions.map(1, column).column);
        }
        assertEquals(source.length() + 1, positions.map(1, source.length() + 100).column);
    }

    @Test
    void splitRangesResumeAfterInsertionsDeletionsAndMultilineReplacements() {
        String source = "abcdefghij";
        var file = Path.of("letters.js");
        String map = NekoSourceMapBuilder.identity(file, source, source);
        String code = "abXX\nYYfi@j";
        String rewritten = NekoSourceMapBuilder.composeRewritten(map, source, code,
                List.of(new NekoSourceMapBuilder.RewriteSpan(2, 5, 2, 7),
                        new NekoSourceMapBuilder.RewriteSpan(6, 8, 8, 8),
                        new NekoSourceMapBuilder.RewriteSpan(9, 9, 9, 10)));
        var registry = new SourceMapRegistry(Path.of("."));
        var positions = registry.artifactPositions(file, rewritten);
        int[] expected = {1, 2, 3, 3, 3, 3, 3, 6, 9, 10, 10, 11};
        for (int i = 0; i < expected.length; i++) {
            var position = positions.map(i < 5 ? 1 : 2, i < 5 ? i + 1 : i - 4);
            assertEquals(1, position.line);
            assertEquals(expected[i], position.column, "rewritten offset " + i);
        }
        String twice = NekoSourceMapBuilder.composeRewritten(rewritten, code, "abXX\nYYfi@!j",
                List.of(new NekoSourceMapBuilder.RewriteSpan(10, 10, 10, 11)));
        var repeated = registry.artifactPositions(file, twice);
        assertEquals(10, repeated.map(2, 6).column);
        assertEquals(10, repeated.map(2, 7).column);
        assertEquals(11, repeated.map(2, 8).column);
    }

    @Test
    void rangeOffsetsUseUnsignedDeltasAndIgnoreInvalidMetadata() {
        var reader = new SourceMapRanges.Reader("ABCgB;;B");
        for (int i = 0; i <= 36; i++) {
            assertEquals(i == 0 || i == 1 || i == 3 || i == 35, reader.nextSegment());
        }
        reader.nextLine();
        assertFalse(reader.nextSegment());
        reader.nextLine();
        assertFalse(reader.nextSegment());
        assertTrue(reader.nextSegment());
        var registry = new SourceMapRegistry(Path.of("."));
        var file = Path.of("bad.js");
        for (var bad : List.of("?", "///////////", "g", "g!")) {
            String map = """
                    {"version":3,"sources":["original.js"],"mappings":"AAAA;AACA","rangeMappings":"%s;A"}
                    """.formatted(bad);
            var positions = registry.artifactPositions(file, map);
            assertEquals(1, positions.map(1, 6).column);
            assertEquals(6, positions.map(2, 6).column);
        }
    }

    @Test
    void emitterAppendsLargeMultilineRangesWithoutQuadraticRescans() {
        int lineCount = 20_000;
        String source = "const x = 1;\n".repeat(lineCount);
        var artifact = assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            var out = new MappedWriter(new SourceText(Path.of("large.jsx"), source, false));
            out.synthetic("// runtime\n");
            out.copy(0, source.length());
            return out.finish(List.of());
        });

        assertEquals("// runtime\n" + source, artifact.code());
        var registry = new SourceMapRegistry(Path.of("."));
        var positions = registry.artifactPositions(Path.of("large.jsx"), artifact.sourceMap());
        assertNull(positions.map(1, 1).path);
        assertEquals(1, positions.map(2, 1).line);
        assertEquals(lineCount, positions.map(lineCount + 1, 1).line);
        assertEquals(7, positions.map(lineCount + 1, 7).column);
        assertNull(positions.map(lineCount + 2, 1).path);
    }

    @Test
    void handlesAllEcmaLineEndingsAndPythonPhysicalLinesIndependently() {
        String source = "\ufeffa\r\nb\rc\nd\u2028e\u2029🍊";
        assertArrayEquals(new int[]{0, 4, 6, 8, 10, 12}, NekoSourceMapBuilder.lineStartOffsets(source));
        assertArrayEquals(new int[]{0, 4, 6, 8}, SourceText.lineStarts(source, true));
        var file = Path.of("input.js");
        var map = NekoSourceMapBuilder.identity(file, source, source);
        var positions = new SourceMapRegistry(Path.of(".")).artifactPositions(file, map);
        assertEquals(6, positions.map(6, 2).line);
        assertEquals(2, positions.map(6, 2).column);
    }

    @Test
    void rewriteMapsReplacementStartOnceAndKeepsGeneratedRegionsUnmapped() {
        String source = "a + b\nc";
        var file = Path.of("input.ts");
        var out = new MappedWriter(new SourceText(file, source, false));
        out.synthetic("pre:");
        out.copy(0, 5);
        out.synthetic(":tail\nhelper\n");
        out.copy(6, 7);
        var artifact = out.finish(List.of());
        String rewritten = "pre:alias\npart:tail\nruntime\nc";
        String map = NekoSourceMapBuilder.composeRewritten(artifact.sourceMap(), artifact.code(), rewritten,
                List.of(new NekoSourceMapBuilder.RewriteSpan(4, 9, 4, 14),
                        new NekoSourceMapBuilder.RewriteSpan(15, 21, 20, 27)));
        var registry = new SourceMapRegistry(Path.of("."));
        registry.register("input.ts", map);
        assertNull(registry.getMappedPosition("input.ts", 1, 1).path);
        assertEquals(1, registry.getMappedPosition("input.ts", 1, 5).column);
        assertEquals(1, registry.getMappedPosition("input.ts", 2, 1).column);
        assertNull(registry.getMappedPosition("input.ts", 2, 5).path);
        assertNull(registry.getMappedPosition("input.ts", 3, 1).path);
        assertEquals(2, registry.getMappedPosition("input.ts", 4, 1).line);
    }

    @Test
    void tsxKeepsOriginalUtf16PositionsInExpressionsForBothRuntimes() throws Exception {
        String source = "\ufeffconst icon = '🍊';\rnamespace UI { export const n = 5 }\u2028"
                + "const tree = <panel title={`🍊 ${UI.n as number}`}>{fail(3 as number)}</panel>";
        var file = Path.of("view.tsx");
        for (var options : List.of(CompileOptions.DEFAULT, CompileOptions.AUTOMATIC_JSX)) {
            var result = EcmaDialect.TSX.compile(file, source, options);
            var generated = new SourceText(file, result.code(), false);
            var original = new SourceText(file, source, false);
            var positions = new SourceMapRegistry(Path.of(".")).artifactPositions(file, result.sourceMap());
            for (String token : List.of("UI.n", "fail")) {
                var at = generated.at(result.code().indexOf(token, result.code().indexOf("tree")));
                var expected = original.at(source.indexOf(token));
                var mapped = positions.map(at.line() + 1, at.column() + 1);
                assertEquals(expected.line() + 1, mapped.line);
                assertEquals(expected.column() + 1, mapped.column);
            }
            if (options.jsxRuntime() == CompileOptions.JsxRuntime.AUTOMATIC) {
                var at = generated.at(result.code().indexOf("import"));
                assertNull(positions.map(at.line() + 1, at.column() + 1).path);
            }
        }
    }
}
