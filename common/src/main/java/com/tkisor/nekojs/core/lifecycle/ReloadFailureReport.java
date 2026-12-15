package com.tkisor.nekojs.core.lifecycle;

import com.tkisor.nekojs.api.ScriptType;
import java.util.Objects;

/// A failed reload, including the script type and the original exception when available.
///
/// @param generation     Sequence number of the failed candidate (monotonic; 0 is the first environment)
/// @param phase          Stage the failure happened in
/// @param sourceLocation Failed script location, or `null` for a stage-level failure
/// @param owner          Owner ID of the failed environment
/// @param domain         Subsystem the failure belongs to
/// @param error          Original exception, if available
public record ReloadFailureReport(
        ScriptType type,
        long generation,
        ReloadPhase phase,
        String sourceLocation,
        String owner,
        String domain,
        Throwable error
) {
    public ReloadFailureReport {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(phase, "phase");
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(domain, "domain");
    }

    /// Formats the failure for commands and logs.
    public String describe() {
        return "reload failed: type=" + type.name
                + " generation=" + generation
                + " phase=" + phase
                + (sourceLocation == null ? "" : " source=" + sourceLocation)
                + " owner=" + owner
                + " domain=" + domain
                + " error=" + (error == null ? "unknown" : RuntimeCommandResultFormatter.errorMessage(error));
    }
}
