package com.tkisor.nekojs.probe2.ir.gen;

import java.util.Objects;

/// One problem found while generating declarations.
///
/// `target` is a description rather than the IR node itself, so a result can be logged or compared
/// without keeping a whole declaration graph alive.
///
/// @param code    a `NEKO-41xx` identifier
/// @param target  the declaration or member the problem belongs to, empty when it is run-wide
/// @param message a human-readable description
public record IrDiagnostic(String code, String target, String message) {
    public IrDiagnostic {
        Objects.requireNonNull(code, "code == null");
        Objects.requireNonNull(target, "target == null");
        Objects.requireNonNull(message, "message == null");
    }

    @Override
    public String toString() {
        return "[" + code + "] " + (target.isEmpty() ? "<run>" : target) + ": " + message;
    }
}
