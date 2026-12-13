package com.tkisor.nekojs.core.error;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.core.lifecycle.NekoReloadException;
import com.tkisor.nekojs.core.lifecycle.ReloadFailureReport;
import com.tkisor.nekojs.network.ErrorSummaryDTO;

import java.util.Objects;

/// Captures a failure's attribution when it is recorded. A later reload cannot change
/// that attribution. Rolling back a candidate keeps its staged errors out of active history.
///
/// @param errorId stable identifier for the script error or reload failure
/// @param scriptType owning script type
/// @param phase phase in which the failure occurred
/// @param owner pipeline component responsible for the diagnostic
/// @param generation generation at recording time, or `-1` if unknown
/// @param recordedDuringCandidate whether the failure occurred before the candidate committed
/// @param sourcePath original or source-mapped path, or `null` if unknown
/// @param line original source line, or `-1` if unknown
/// @param column original source column, or `-1` if unknown
/// @param moduleIdentity executing module or reload domain, or `null` if unknown
/// @param cacheRevision prepared module cache key, or `null` if unavailable
/// @param message bounded single-line error message
/// @param cause bounded single-line cause summary, never blank
public record ScriptDiagnosticRecord(
        String errorId,
        ScriptType scriptType,
        DiagnosticPhase phase,
        String owner,
        long generation,
        boolean recordedDuringCandidate,
        String sourcePath,
        int line,
        int column,
        String moduleIdentity,
        String cacheRevision,
        String message,
        String cause
) {
    /** Stable diagnostic owner label for cancelled or resource-exhausted evaluations. */
    public static final String OWNER_WATCHDOG = "Runaway Watchdog";
    /** Owner name for transactional reload failures and candidate cancellation. */
    public static final String OWNER_RUNTIME_RELOAD = "Runtime Reload";

    public ScriptDiagnosticRecord {
        Objects.requireNonNull(errorId, "errorId");
        Objects.requireNonNull(scriptType, "scriptType");
        Objects.requireNonNull(phase, "phase");
        Objects.requireNonNull(owner, "owner");
        message = message == null || message.isBlank() ? "Unknown error" : message;
        cause = cause == null || cause.isBlank() ? "unknown" : cause;
        sourcePath = sourcePath == null || sourcePath.isBlank() ? null : sourcePath;
        moduleIdentity = moduleIdentity == null || moduleIdentity.isBlank() ? null : moduleIdentity;
        cacheRevision = cacheRevision == null || cacheRevision.isBlank() ? null : cacheRevision;
    }

    /// Records a failed reload without replacing the exception used by commands and logs.
    public static ScriptDiagnosticRecord ofReloadFailure(NekoReloadException failure) {
        Objects.requireNonNull(failure, "failure");
        ReloadFailureReport report = failure.report();
        return new ScriptDiagnosticRecord(
                "nekojs:reload/" + report.type().name() + "/" + report.generation() + "/" + report.phase(),
                report.type(),
                DiagnosticPhase.RELOAD_CANCEL,
                OWNER_RUNTIME_RELOAD,
                report.generation(),
                true,
                blankToNull(report.sourceLocation()),
                -1,
                -1,
                blankToNull(report.domain()),
                null,
                boundedMessage(report.error() == null ? failure.getMessage() : report.error().toString()),
                ScriptDiagnostics.boundedCause(report.error() == null ? failure : report.error()));
    }

    /// Uses the caller's full message for the dashboard instead of the bounded log message.
    public ErrorSummaryDTO toErrorSummary(
            int occurrenceCount, String displayPath, String legacyMessage, String fullDetails) {
        return new ErrorSummaryDTO(
                errorId,
                displayPath,
                line,
                occurrenceCount,
                legacyMessage,
                fullDetails == null ? "" : fullDetails);
    }

    /**
     * The open-action projection used by the external IDE workspace (non-GUI path). Returns
     * {@code null} when no locatable authored source exists.
     */
    public DiagnosticOpenAction openAction() {
        if (sourcePath == null || line < 0) {
            return null;
        }
        return new DiagnosticOpenAction(DiagnosticOpenAction.ACTION_OPEN_SOURCE,
                scriptType, owner, generation, sourcePath, line, column);
    }

    /** Stable English attribution line for logs and the user report; no repair hints. */
    public String describe() {
        StringBuilder text = new StringBuilder("script-diagnostic id=").append(errorId)
                .append(" type=").append(scriptType.name)
                .append(" phase=").append(phase)
                .append(" owner=").append(owner)
                .append(" generation=").append(generation)
                .append(" candidate=").append(recordedDuringCandidate);
        if (sourcePath != null) {
            text.append(" source=").append(sourcePath);
            if (line > 0) {
                text.append(':').append(line);
                if (column > 0) {
                    text.append(':').append(column);
                }
            }
        }
        if (moduleIdentity != null) {
            text.append(" module=").append(moduleIdentity);
        }
        if (cacheRevision != null) {
            text.append(" cacheRevision=").append(cacheRevision);
        }
        text.append(" cause=").append(cause);
        return text.toString();
    }

    static String boundedMessage(String message) {
        return ScriptDiagnostics.boundedText(message, ScriptDiagnostics.MESSAGE_BOUND);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
