package com.tkisor.nekojs.probe2.ir.gen;

import com.tkisor.nekojs.probe2.ir.IrRoot;

import java.util.List;

/// The outcome of one generation run.
///
/// Diagnostics are collected rather than thrown: one broken class must not cost the others their
/// declarations, and a plugin failure must not be swallowed either.
///
/// @param root        the declarations produced, including plugin additions
/// @param diagnostics problems found while generating, in discovery order
public record IrGenerationResult(IrRoot root, List<IrDiagnostic> diagnostics) {
    public IrGenerationResult {
        diagnostics = List.copyOf(diagnostics);
    }

    public boolean isClean() {
        return diagnostics.isEmpty();
    }
}
