package com.tkisor.nekojs.probe2.ir.transform;

import com.tkisor.nekojs.probe2.ir.ClassDecl;
import com.tkisor.nekojs.probe2.ir.Code;
import com.tkisor.nekojs.probe2.ir.CodePath;
import com.tkisor.nekojs.probe2.ir.IrRoot;
import org.jetbrains.annotations.Nullable;

/// Everything a transformer may reach beyond the declaration it is editing.
///
/// # Cross-declaration requests
/// [#type(Class)] builds the requested declaration on demand if it has not been generated yet, so a
/// transformer can rely on other types being available without knowing the generation order. The
/// result depends on the target's state:
///
/// - not started — the full generation chain runs for it first, then its finished declaration is
///   returned;
/// - already finished — the finished declaration is returned, including every transformer's edits;
/// - in progress, that is the request forms a cycle — the declaration as of the end of generation,
///   before or during transformation, is returned.
///
/// Because generation is entered in [IrRoot] path order and results are memoised, the outcome does
/// not depend on transformer registration order. The price is the third case: a transformer cannot
/// observe another plugin's edits to a declaration inside the cycle it belongs to. Supporting that
/// would require declared inter-declaration dependencies, topological ordering and cycle detection.
///
/// [#type(CodePath)] cannot build anything, because a path alone does not identify a class that may
/// be loaded; it only reports what the run already contains.
///
/// # Errors
/// [#error] records a diagnostic without aborting the run. Plugin failures must not stop a
/// generation, and they must not be swallowed either.
public interface IrTransformContext {

    /// The adapter that maps `java.lang.reflect.Type` into the IR type model.
    TypeAdapter types();

    /// The declarations being generated.
    IrRoot root();

    /// @return the declaration for `path`, `null` when this run contains no such type
    @Nullable ClassDecl type(CodePath path);

    /// Generates `cls` on demand and returns its declaration.
    ///
    /// @return the declaration for `cls`, `null` when generation failed
    /// @see IrTransformContext for what the result contains while a cycle is in progress
    @Nullable ClassDecl type(Class<?> cls);

    /// Records a diagnostic for `target`.
    ///
    /// @param target the offending declaration or member, `null` for a run-wide problem
    /// @param code   a `NEKO-41xx` identifier
    /// @param message a human-readable description
    void error(@Nullable Code target, String code, String message);
}
