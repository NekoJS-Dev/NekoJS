package com.tkisor.nekojs.core.lifecycle;

import com.tkisor.nekojs.core.pack.PackScriptView;
import com.tkisor.nekojs.script.FileReloadResult;

/** Formats lifecycle results for loader command output without exposing stack traces. */
public final class RuntimeCommandResultFormatter {

    private RuntimeCommandResultFormatter() {}

    public static String reloadResult(NekoRuntimeRoot.ReloadResult result, boolean activeIsolated) {
        if (result.success()) {
            String phase = "generation=" + result.generation() + " phase=" + result.phase() + cleanupSummary(result);
            if (result.phase() == ReloadPhase.FILE) {
                return "NekoJS " + result.type().name + " script reload completed: " + phase
                        + source(result.sourceLocation());
            }
            if (result.nonTransactional()) {
                return "NekoJS " + result.type().name + " reload completed non-transactionally: " + phase
                        + source(result.sourceLocation())
                        + (result.requiresLoaderRestart()
                                ? "; restart the game/loader for a clean STARTUP state." : ".");
            }
            return "NekoJS " + result.type().name + " reload committed: " + phase;
        }

        String message = "reload failed: type=" + result.type().name
                + " generation=" + result.generation()
                + " phase=" + result.phase()
                + source(result.sourceLocation())
                + " owner=ScriptManager[" + result.type().name + "]"
                + (result.error() == null ? "" : " error=" + errorMessage(result.error()));
        if (result.fileResult() != null) {
            var file = result.fileResult();
            if (file.outcome() == FileReloadResult.Outcome.PARTIAL) message += "; partial reload";
            var failed = file.entries().stream().filter(entry -> entry.status() == PackScriptView.Status.FAILED)
                    .map(PackScriptView::scriptId).findFirst();
            if (failed.isPresent()) message += "; failed entry=" + failed.get();
        }
        if (activeIsolated) {
            return message + "; active generation remains isolated; explicit full reload is required.";
        }
        if (result.requiresLoaderRestart()) {
            return message + "; restart the game/loader for a clean STARTUP state.";
        }
        return message + (result.phase() == ReloadPhase.FILE
                ? "; active runtime was not switched; use a full reload to reconcile it."
                : "; no active generation was changed.");
    }

    public static String reloadFailure(ReloadFailureReport report, boolean activeIsolated) {
        return report.describe() + (activeIsolated
                ? "; active generation remains isolated; explicit full reload is required."
                : "; candidate was discarded and the active generation remains unchanged.");
    }

    public static String postReloadFailure(NekoRuntimeRoot.ReloadResult result, String stage, Throwable failure) {
        return "NekoJS " + result.type().name + " reload committed (generation=" + result.generation()
                + " phase=" + result.phase() + "); post-reload " + stage + " failed"
                + (failure == null ? "." : ": " + errorMessage(failure)) + cleanupSummary(result);
    }

    private static String cleanupSummary(NekoRuntimeRoot.ReloadResult result) {
        if (result.cleanupFailures().isEmpty()) return "";
        return " (previous generation cleanup failures: " + result.cleanupFailures().size() + ", see log)";
    }

    public static String testResult(NekoRuntimeRoot.TestRunResult result) {
        if (!result.isConfigured()) {
            return "NekoJS TEST scripts are not configured.";
        }
        if (!result.isCompleted()) return "NekoJS TEST scripts did not complete.";
        var report = result.testRunReport();
        if (report == null) return "NekoJS TEST scripts completed; assertion results are unavailable.";
        String assertions = report.assertionsPassed() == null ? "not observed"
                : report.assertionsPassed() ? "passed" : "failed";
        return "NekoJS TEST execution completed=" + report.executionCompleted()
                + " executionSucceeded=" + report.executionSucceeded()
                + "; assertions " + assertions + ": passed=" + report.passed() + " failed=" + report.failed() + ".";
    }

    public static boolean testExecutionSucceeded(NekoRuntimeRoot.TestRunResult result) {
        var report = result.testRunReport();
        return result.isConfigured() && result.isCompleted() && (report == null
                || (report.executionSucceeded() && !Boolean.FALSE.equals(report.assertionsPassed())));
    }

    public static String testResultKey(NekoRuntimeRoot.TestRunResult result) {
        if (!result.isConfigured()) return "nekojs.command.test.not_configured";
        if (!result.isCompleted()) return "nekojs.command.test.incomplete";
        var report = result.testRunReport();
        if (report == null) return "nekojs.command.test.unavailable";
        if (!report.executionSucceeded()) return "nekojs.command.test.execution_failed";
        if (Boolean.FALSE.equals(report.assertionsPassed())) return "nekojs.command.test.assertions_failed";
        return report.assertionsPassed() == null ? "nekojs.command.test.no_assertions" : "nekojs.command.test.passed";
    }

    public static Object[] testResultArguments(NekoRuntimeRoot.TestRunResult result) {
        var report = result.testRunReport();
        return report == null ? new Object[] {0, 0} : new Object[] {report.passed(), report.failed()};
    }

    private static String source(String sourceLocation) {
        return sourceLocation == null || sourceLocation.isBlank() ? "" : " source=" + sourceLocation;
    }

    /**
     * User-facing error text: the first non-blank line of the message only (never embedded stack frames).
     * The exception class name and full stack trace stay in logs (callers log the throwable); a null/blank
     * message falls back to the simple class name so the failure line never ends up with an empty reason.
     */
    static String errorMessage(Throwable error) {
        String message = error.getMessage();
        if (message == null || message.isBlank()) {
            return error.getClass().getSimpleName();
        }
        int lineBreak = indexOfLineBreak(message);
        if (lineBreak < 0) {
            return message;
        }
        String firstLine = message.substring(0, lineBreak).trim();
        if (!firstLine.isEmpty()) {
            return firstLine;
        }
        for (String line : message.split("\\R")) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) {
                return trimmed;
            }
        }
        return error.getClass().getSimpleName();
    }

    private static int indexOfLineBreak(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\n' || c == '\r') {
                return i;
            }
        }
        return -1;
    }
}
