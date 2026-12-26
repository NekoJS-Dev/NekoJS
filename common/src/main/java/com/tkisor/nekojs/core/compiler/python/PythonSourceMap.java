package com.tkisor.nekojs.core.compiler.python;

import com.tkisor.nekojs.core.compiler.NekoSourceMapBuilder;

import java.util.List;

/// Builds a v3 source-map JSON mapping generated JS lines back to the original Python source at
/// statement granularity, for [PythonToJsCompiler]. Delegates VLQ encoding and v3 JSON assembly
/// to [NekoSourceMapBuilder].
final class PythonSourceMap {

    private PythonSourceMap() {}

    /// @param file       the source file name (also used as the lone `sources` entry)
    /// @param source     the original Python source (included verbatim as `sourcesContent`)
    /// @param mappings   zero-based `{generatedJsLine, originalPythonLine, originalPythonColumn}` positions
    /// @param totalLines number of generated (JS) lines
    static String build(String file, String source, List<int[]> mappings, int totalLines) {
        return NekoSourceMapBuilder.fromLineMappings(file, source, mappings, totalLines);
    }
}
