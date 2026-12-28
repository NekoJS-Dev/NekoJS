package com.tkisor.nekojs.core.compiler.frontend;

import com.tkisor.nekojs.api.compiler.ScriptCompileResult;
import com.tkisor.nekojs.core.compiler.source.SourceText.Position;

import java.util.List;

/// The only per-file state which can outlive a successful compilation.
public record Compilation(ScriptCompileResult artifact, List<Finding> findings) {
    public Compilation { findings = List.copyOf(findings); }

    public record Finding(String kind, Position position, Position declaration, String message) {}
}
