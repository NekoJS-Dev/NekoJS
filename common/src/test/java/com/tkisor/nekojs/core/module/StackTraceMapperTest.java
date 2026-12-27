package com.tkisor.nekojs.core.module;

import com.tkisor.nekojs.core.error.SourceMapRegistry;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class StackTraceMapperTest {
    @Test
    void parenthesizedFramesKeepThePathAndSeparateLineAndColumn() {
        for (String path : List.of("compiled.js", "C:\\game dir\\compiled.js", "file:///C:/compiled.js")) {
            StackTraceMapper mapper = new StackTraceMapper((file, line, column) -> {
                assertEquals(path, file);
                assertEquals(47, line);
                return new SourceMapRegistry.OriginalPosition("author.ts", 9, column + 2, null, null);
            }, new NekoEsmVirtualModuleRegistry(Path.of(".")));
            assertEquals("at start (author.ts:9:10)\nat start (author.ts:9)",
                    mapper.mapStackText("at start (" + path + ":47:8)\nat start (" + path + ":47)"));
        }
    }
}
