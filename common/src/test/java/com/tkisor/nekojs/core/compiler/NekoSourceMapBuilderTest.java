package com.tkisor.nekojs.core.compiler;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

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
        assertEquals("AAAA,CAAC,CAAC,CAAC;AACH,CAAC,CAAC;AAAF",
                map.get("mappings").getAsString());
        String utf16 = "😀\r\nx\n";
        JsonObject utf16Map = JsonParser.parseString(
                NekoSourceMapBuilder.identity(Path.of("unicode.js"), utf16, utf16)).getAsJsonObject();
        assertEquals("AAAA,CAAC,CAAC,CAAC;AACH,CAAC;AAAD",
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
        assertEquals("AAAA,CAAC,CAAC,CAAC,CAAC,CAAC,CAAC,CAAC,CAAC",
                parsed.get("mappings").getAsString().split(";", 2)[0]);
    }

    @Test
    void emitterAppendsLargeMultilineRangesWithoutQuadraticRescans() {
        int lineCount = 20_000;
        String source = "const x = 1;\n".repeat(lineCount);
        NekoSourceMapBuilder.Emitter emitter = assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            NekoSourceMapBuilder.Emitter out = NekoSourceMapBuilder.emitter(Path.of("large.jsx"), source);
            out.appendOriginalRange(0, source.length());
            return out;
        });

        assertEquals(source, emitter.code(), "bulk original range append must preserve exact source text");
        List<NekoSourceMapBuilder.Mapping> mappings = emitter.mappings();
        assertEquals(lineCount, mappings.size(), "trailing newline must not emit an extra mapping past range end");
        assertEquals(new NekoSourceMapBuilder.Mapping(0, 0, 0, 0), mappings.get(0));
        assertEquals(new NekoSourceMapBuilder.Mapping(lineCount - 1, 0, lineCount - 1, 0),
                mappings.get(lineCount - 1));

        JsonObject shifted = JsonParser.parseString(emitter.sourceMap(1)).getAsJsonObject();
        String[] lines = shifted.get("mappings").getAsString().split(";", -1);
        assertEquals("", lines[0], "prepended unmapped line must be empty");
        assertEquals("AAAA", lines[1], "first mapped line must follow the prepended line");
        assertEquals(lineCount + 1, lines.length);
    }
}
