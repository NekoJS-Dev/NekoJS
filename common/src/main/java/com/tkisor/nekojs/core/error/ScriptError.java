package com.tkisor.nekojs.core.error;

import com.tkisor.nekojs.core.module.esm.NekoEsmDiagnostic;
import com.tkisor.nekojs.core.module.esm.NekoEsmLinkException;
import com.tkisor.nekojs.script.ScriptContainer;
import com.tkisor.nekojs.api.ScriptType;
import graal.graalvm.polyglot.PolyglotException;
import graal.graalvm.polyglot.SourceSection;
import graal.graalvm.polyglot.Context;
import com.tkisor.nekojs.api.data.ScriptId;
import com.tkisor.nekojs.core.module.NekoVirtualModuleView;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

public class ScriptError {
    private final ScriptId errorId;
    private final ScriptContainer script;
    private final ScriptType scriptType;
    private final Throwable rawException;

    private String errorMessage;
    private int lineNumber = -1;
    private int columnNumber = -1;
    private String originalSymbolName = null;
    private String sourceCodeSnippet = "";
    private String errorPath = null;

    private String fallbackPath = "Unknown location";

    private volatile int occurrenceCount = 1;
    private final DefaultErrorTracker tracker;
    private final NekoSourceMapView sourceMaps;
    private final NekoVirtualModuleView virtualModules;
    /** Generation the error was recorded under (-1 when none was published); frozen with the Context view. */
    private final long recordedGeneration;
    private final boolean recordedDuringCandidate;
    private final ScriptDiagnostics.Classification classification;
    /** Frozen diagnostic record: built once after parsing and never mutated afterwards. */
    private ScriptDiagnosticRecord diagnostic;

    private ScriptError(Context context, ScriptContainer script, Throwable rawException, DefaultErrorTracker tracker) {
        this(context, script, rawException, tracker, null);
    }

    private ScriptError(Context context, ScriptContainer script, Throwable rawException, DefaultErrorTracker tracker,
                        String callbackKind) {
        this.tracker = tracker;
        this.errorId = script.id;
        this.script = script;
        this.scriptType = script.type;
        this.rawException = rawException;
        this.classification = ScriptDiagnostics.classify(rawException, callbackKind);
        DefaultErrorTracker.ModuleViews views = tracker.moduleViews(context, script.type);
        this.sourceMaps = views.sourceMaps();
        this.virtualModules = views.virtualModules();
        this.recordedGeneration = views.generation();
        this.recordedDuringCandidate = views.candidate();
    }

    private ScriptError(Context context, ScriptType scriptType, ScriptId errorId, String fallbackPath,
                        Throwable rawException, DefaultErrorTracker tracker) {
        this(context, scriptType, errorId, fallbackPath, rawException, tracker, null);
    }

    private ScriptError(Context context, ScriptType scriptType, ScriptId errorId, String fallbackPath,
                        Throwable rawException, DefaultErrorTracker tracker, String callbackKind) {
        this.tracker = tracker;
        this.errorId = errorId;
        this.script = null;
        this.scriptType = scriptType;
        this.fallbackPath = fallbackPath;
        this.rawException = rawException;
        this.classification = ScriptDiagnostics.classify(rawException, callbackKind);
        DefaultErrorTracker.ModuleViews views = tracker.moduleViews(context, scriptType);
        this.sourceMaps = views.sourceMaps();
        this.virtualModules = views.virtualModules();
        this.recordedGeneration = views.generation();
        this.recordedDuringCandidate = views.candidate();
    }

    /// Creates a script error. All factories run [#parseException()] after construction
    /// so diagnostics can use the initialized module views.
    public static ScriptError create(ScriptContainer script, Throwable rawException, DefaultErrorTracker tracker) {
        return create(null, script, rawException, tracker);
    }

    public static ScriptError create(Context context, ScriptContainer script, Throwable rawException,
                                     DefaultErrorTracker tracker) {
        ScriptError error = new ScriptError(context, script, rawException, tracker);
        error.parseException();
        return error;
    }

    /// Creates a callback or event error without a script container.
    /// @see #create(ScriptContainer, Throwable, DefaultErrorTracker)
    public static ScriptError create(ScriptType scriptType, ScriptId errorId, String fallbackPath, Throwable rawException, DefaultErrorTracker tracker) {
        return create(null, scriptType, errorId, fallbackPath, rawException, tracker);
    }

    public static ScriptError create(Context context, ScriptType scriptType, ScriptId errorId,
                                     String fallbackPath, Throwable rawException, DefaultErrorTracker tracker) {
        return create(context, scriptType, errorId, fallbackPath, rawException, tracker, null);
    }

    static ScriptError create(Context context, ScriptType scriptType, ScriptId errorId,
                              String fallbackPath, Throwable rawException, DefaultErrorTracker tracker,
                              String callbackKind) {
        ScriptError error = new ScriptError(context, scriptType, errorId, fallbackPath, rawException, tracker,
                callbackKind);
        error.parseException();
        return error;
    }

    private void parseException() {
        ErrorSignature signature = parseSignature(tracker, rawException, script, scriptType, sourceMaps,
                virtualModules, classification);
        applySignature(signature);
        this.diagnostic = buildDiagnostic(signature);
    }

    /**
     * Freezes the diagnostic record: built once, read-only afterwards. Field priority: the staged
     * pipeline error's ({@link com.tkisor.nekojs.core.module.NekoModuleError}) attribution wins,
     * then the source-mapped authored location. Without a location the sourcePath stays null; it is
     * never a UI fallback path.
     */
    private ScriptDiagnosticRecord buildDiagnostic(ErrorSignature signature) {
        String sourcePath = classification.stagedSourcePath();
        if (sourcePath == null) {
            sourcePath = signature.errorPath;
        }
        String moduleIdentity = classification.moduleIdentity();
        if (moduleIdentity == null && sourceMapsHasLocation(signature)) {
            // Mappable case: the executing module identity is the pre-mapping generated display
            // path; without a mapping it equals the source path.
            moduleIdentity = signature.displayPath;
        }
        int line = classification.stagedLine() > 0 ? classification.stagedLine() : signature.lineNumber;
        int column = classification.stagedColumn() > 0 ? classification.stagedColumn() : signature.columnNumber;
        String cacheRevision = cacheRevisionOf(signature, sourcePath);
        return new ScriptDiagnosticRecord(
                errorId.toString(),
                scriptType,
                classification.phase(),
                classification.owner(),
                recordedGeneration,
                recordedDuringCandidate,
                sourcePath,
                line,
                column,
                moduleIdentity,
                cacheRevision,
                ScriptDiagnostics.boundedText(getErrorMessage(), ScriptDiagnostics.MESSAGE_BOUND),
                ScriptDiagnostics.boundedCause(rawException));
    }

    /** Whether the signature carries a real (non-fallback) source location: a mapped or ESM-diagnostic path. */
    private static boolean sourceMapsHasLocation(ErrorSignature signature) {
        return signature.errorPath != null && !signature.errorPath.isBlank() && signature.hasLocation;
    }

    /// Looks up the cache revision by generated display path when available, then by
    /// source path. Returns `null` if neither has a registered revision.
    private String cacheRevisionOf(ErrorSignature signature, String sourcePath) {
        if (sourceMapsHasLocation(signature) && signature.displayPath != null) {
            String revision = sourceMaps.mappedCacheRevision(signature.displayPath);
            if (revision != null) {
                return revision;
            }
        }
        return sourcePath == null ? null : sourceMaps.mappedCacheRevision(sourcePath);
    }

    /** Frozen diagnostic record: immutable after creation; mutable occurrence counts stay behind the existing getters. */
    public ScriptDiagnosticRecord diagnostic() {
        return diagnostic;
    }

    /// Extracts the message and location for deduplication and [#parseException()]
    /// without reading the source file.
    static ErrorSignature parseSignature(DefaultErrorTracker tracker, Throwable rawException, ScriptContainer script) {
        ScriptType type = script == null ? null : script.type;
        DefaultErrorTracker.ModuleViews views = tracker.moduleViews(null, type);
        return parseSignature(tracker, rawException, script, type, views.sourceMaps(), views.virtualModules());
    }

    static ErrorSignature parseSignature(DefaultErrorTracker tracker, Throwable rawException,
        ScriptContainer script, ScriptType type) {
        DefaultErrorTracker.ModuleViews views = tracker.moduleViews(null, type);
        return parseSignature(tracker, rawException, script, type, views.sourceMaps(), views.virtualModules());
    }

    static ErrorSignature parseSignature(DefaultErrorTracker tracker, Throwable rawException,
                                         ScriptContainer script, ScriptType type,
                                         NekoSourceMapView sourceMaps,
                                         NekoVirtualModuleView virtualModules) {
        return parseSignature(tracker, rawException, script, type, sourceMaps, virtualModules,
                ScriptDiagnostics.classify(rawException, null));
    }

    private static ErrorSignature parseSignature(DefaultErrorTracker tracker, Throwable rawException,
                                                 ScriptContainer script, ScriptType type,
                                                 NekoSourceMapView sourceMaps, NekoVirtualModuleView virtualModules,
                                                 ScriptDiagnostics.Classification classification) {
        Throwable primary = primaryCause(rawException);
        if (primary instanceof NekoEsmLinkException linkException) {
            NekoEsmDiagnostic diagnostic = linkException.diagnostic();
            if (diagnostic == null) {
                return new ErrorSignature(bestMessage(primary), null, -1, -1, null, false, false, null, "",
                        null, false);
            }
            String message = diagnostic.message();
            String errorPath = diagnostic.file() != null ? pathToDisplay(tracker, diagnostic.file()) : null;
            return new ErrorSignature(message != null ? message : "Unknown error", errorPath,
                    diagnostic.line(), diagnostic.column(), null, true, true, null, "",
                    errorPath, true);
        }
        PolyglotException polyglotException = ScriptDiagnostics.findPolyglot(rawException);
        if (polyglotException != null) {
            String errorMessage = bestMessage(primary);
            SourceSection sourceLocation = bestUserSourceLocation(tracker, polyglotException, script, type, virtualModules);
            if (sourceLocation != null) {
                int rawLine = sourceLocation.getStartLine();
                int rawColumn = sourceLocation.getStartColumn();
                CharSequence chars = sourceLocation.getCharacters();
                String jsSnippet = chars != null ? chars.toString().trim() : "";

                String displayPath = extractRelativePath(tracker, type, sourceLocation, virtualModules);
                SourceMapRegistry.OriginalPosition pos = executionPosition(classification,
                        sourceMaps.getMappedPosition(displayPath, rawLine, rawColumn));
                String errorPath = pos.path != null && !pos.path.isBlank() ? pos.path : displayPath;
                return new ErrorSignature(errorMessage, errorPath, pos.line, pos.column, pos.name,
                        true, false, pos.sourceContent, usefulFallbackSnippet(jsSnippet),
                        displayPath, true);
            }
        }
        if (hasExecutionLocation(classification)) {
            return new ErrorSignature(bestMessage(primary), classification.stagedSourcePath(),
                    classification.stagedLine(), classification.stagedColumn(), null, true, false,
                    null, "", classification.moduleIdentity(), true);
        }
        return new ErrorSignature(bestMessage(primary), null, -1, -1, null, false, false, null, "",
                null, false);
    }

    private static boolean hasExecutionLocation(ScriptDiagnostics.Classification classification) {
        return classification.phase() == DiagnosticPhase.EXECUTION
                && classification.stagedSourcePath() != null && classification.stagedLine() > 0;
    }

    /// The module loader already accounts for generated wrapper lines. Use its authored
    /// location for the concise message, snippet, first guest frame and deduplication.
    private static SourceMapRegistry.OriginalPosition executionPosition(
            ScriptDiagnostics.Classification classification, SourceMapRegistry.OriginalPosition mapped) {
        if (!hasExecutionLocation(classification)) return mapped;
        return new SourceMapRegistry.OriginalPosition(classification.stagedSourcePath(), classification.stagedLine(),
                classification.stagedColumn() > 0 ? classification.stagedColumn() : mapped.column,
                mapped.name, mapped.sourceContent);
    }

    /** Copies the lightweight parse result into the instance fields; only {@code buildSnippet} reads the source file. */
    private void applySignature(ErrorSignature signature) {
        this.errorMessage = signature.errorMessage;
        this.errorPath = signature.errorPath;
        this.lineNumber = signature.lineNumber;
        this.columnNumber = signature.columnNumber;
        this.originalSymbolName = signature.originalSymbolName;
        if (!signature.buildSnippet) {
            this.sourceCodeSnippet = "";
            return;
        }
        // ESM diagnostics take the snippet path from getDisplayPath(), matching parseEsmDiagnostic;
        // Polyglot exceptions use errorPath.
        String snippetPath = signature.snippetFromDisplayPath ? getDisplayPath() : signature.errorPath;
        this.sourceCodeSnippet = buildSourceSnippet(snippetPath, signature.sourceContent, signature.fallbackSnippet);
    }

    /** Lightweight parse result (package-visible): error message, mapped line and column, plus other signature fields. */
    static final class ErrorSignature {
        final String errorMessage;
        final String errorPath;
        final int lineNumber;
        final int columnNumber;
        final String originalSymbolName;
        /** true means the source file must be read to build the snippet; false means the snippet is an empty string. */
        final boolean buildSnippet;
        /** true takes the snippet path from getDisplayPath() (ESM diagnostics); false uses errorPath (Polyglot exceptions). */
        final boolean snippetFromDisplayPath;
        final String sourceContent;
        final String fallbackSnippet;
        /** Pre-mapping generated display path (Polyglot location) or ESM diagnostic display path; null without a location. */
        final String displayPath;
        /** Whether a real source location was present (Polyglot source location or ESM diagnostic). */
        final boolean hasLocation;

        ErrorSignature(String errorMessage, String errorPath, int lineNumber, int columnNumber, String originalSymbolName,
                       boolean buildSnippet, boolean snippetFromDisplayPath, String sourceContent, String fallbackSnippet,
                       String displayPath, boolean hasLocation) {
            this.errorMessage = errorMessage;
            this.errorPath = errorPath;
            this.lineNumber = lineNumber;
            this.columnNumber = columnNumber;
            this.originalSymbolName = originalSymbolName;
            this.buildSnippet = buildSnippet;
            this.snippetFromDisplayPath = snippetFromDisplayPath;
            this.sourceContent = sourceContent;
            this.fallbackSnippet = fallbackSnippet;
            this.displayPath = displayPath;
            this.hasLocation = hasLocation;
        }
    }

    private String buildSourceSnippet(String displayPath, String sourceContent, String fallbackSnippet) {
        List<String> sourceLines = null;
        try {
            Path sourcePath = tracker.paths().root().resolve(displayPath).normalize().toAbsolutePath();
            Path root = tracker.paths().root().normalize().toAbsolutePath();
            if (sourcePath.startsWith(root) && Files.exists(sourcePath) && this.lineNumber > 0) {
                sourceLines = Files.readAllLines(sourcePath);
            }
        } catch (Exception ignored) { // source file unreadable → use embedded source content fallback
        }
        if ((sourceLines == null || sourceLines.isEmpty()) && sourceContent != null && !sourceContent.isEmpty()) {
            sourceLines = sourceContent.lines().toList();
        }
        if (sourceLines == null || this.lineNumber <= 0) {
            return fallbackSnippet;
        }

        int lineIndex = this.lineNumber - 1;
        if (lineIndex < 0 || lineIndex >= sourceLines.size()) {
            return fallbackSnippet;
        }
        int start = Math.max(0, lineIndex - 2);
        int end = Math.min(sourceLines.size() - 1, lineIndex + 2);
        StringBuilder snippet = new StringBuilder();

        for (int i = start; i <= end; i++) {
            int displayLine = i + 1;
            snippet.append(displayLine == this.lineNumber ? " > " : "   ");
            snippet.append(displayLine).append(" | ").append(sourceLines.get(i)).append("\n");

            if (displayLine == this.lineNumber && this.columnNumber > 0) {
                snippet.append("     | ").append(" ".repeat(Math.max(0, this.columnNumber - 1))).append("^\n");
            }
        }

        return snippet.toString().stripTrailing();
    }

    public void incrementOccurrence() {
        this.occurrenceCount++;
    }

    public void setOccurrenceCount(int occurrenceCount) {
        this.occurrenceCount = occurrenceCount;
    }

    public ScriptId getErrorId() { return errorId; }

    public ScriptContainer getScript() { return script; }

    public ScriptType getScriptType() { return scriptType; }

    public Throwable getRawException() { return rawException; }

    NekoSourceMapView capturedSourceMaps() { return sourceMaps; }

    NekoVirtualModuleView capturedVirtualModules() { return virtualModules; }

    public int getLineNumber() { return lineNumber; }

    public int getColumnNumber() { return columnNumber; }

    public String getOriginalSymbolName() { return originalSymbolName; }

    public String getSourceCodeSnippet() { return sourceCodeSnippet; }

    public int getOccurrenceCount() { return occurrenceCount; }

    public String getErrorMessage() { return errorMessage != null ? errorMessage : "Unknown error"; }

    public String getDisplayPath() {
        if (errorPath != null && !errorPath.isBlank()) {
            return errorPath;
        }
        if (script != null) {
            return pathToDisplay(tracker, script.path);
        }
        return fallbackPath;
    }

    private static String extractRelativePath(DefaultErrorTracker tracker, ScriptType type,
                                               SourceSection sourceLocation, NekoVirtualModuleView virtualModules) {
        if (sourceLocation == null || sourceLocation.getSource() == null) return "Unknown location";
        return tracker.extractRelativePath(type, sourceLocation.getSource(), virtualModules);
    }

    private static String pathToDisplay(DefaultErrorTracker tracker, Path path) {
        if (path == null) {
            return "Unknown location";
        }
        try {
            return tracker.paths().root().relativize(path.normalize().toAbsolutePath()).toString().replace('\\', '/');
        } catch (Exception ignored) { // path relativize fails (different filesystem) → return absolute path
            return path.toString().replace('\\', '/');
        }
    }

    public String getLogDetailText(boolean concise) {
        return concise ? getConciseDetailText() : getFullDetailText();
    }

    public String getConciseDetailText() {
        StringBuilder sb = new StringBuilder();
        sb.append("环境: ").append(scriptType != null ? scriptType.name() : "未知").append("\n");
        sb.append("位置: ").append(getDisplayPath());
        if (lineNumber > 0) {
            sb.append(":").append(lineNumber);
            if (columnNumber > 0) {
                sb.append(":").append(columnNumber);
            }
        }
        sb.append("\n");
        sb.append("原因: ").append(conciseMessage(getErrorMessage())).append("\n");
        if (occurrenceCount > 1) {
            sb.append("频次: 连续发生了 ").append(occurrenceCount).append(" 次\n");
        }
        if (!sourceCodeSnippet.isEmpty()) {
            sb.append("\n").append(sourceCodeSnippet).append("\n");
        }
        PolyglotException polyglotException = ScriptDiagnostics.findPolyglot(rawException);
        if (polyglotException != null) {
            String trace = firstGuestFrame(polyglotException);
            if (!trace.isEmpty()) {
                sb.append("\n").append(trace);
            }
        }
        return sb.toString().stripTrailing();
    }

    private static String conciseMessage(String message) {
        if (message == null || message.isBlank()) {
            return "Unknown error";
        }
        String normalized = message.strip();
        int syntaxStart = normalized.indexOf("SyntaxError:");
        if (syntaxStart >= 0) {
            int lineBreak = normalized.indexOf('\n', syntaxStart);
            return lineBreak >= 0 ? normalized.substring(syntaxStart, lineBreak).strip() : normalized.substring(syntaxStart).strip();
        }
        int causedBy = normalized.lastIndexOf(": ");
        if (causedBy > 0 && causedBy + 2 < normalized.length()) {
            String tail = normalized.substring(causedBy + 2).strip();
            if (!tail.isBlank()) {
                return tail;
            }
        }
        return normalized;
    }

    private static String usefulFallbackSnippet(String snippet) {
        if (snippet == null) {
            return "";
        }
        String trimmed = snippet.trim();
        return trimmed.length() <= 1 ? "" : trimmed;
    }

    private static SourceSection bestUserSourceLocation(DefaultErrorTracker tracker, PolyglotException exception,
                                                        ScriptContainer script, ScriptType type,
                                                        NekoVirtualModuleView virtualModules) {
        SourceSection fallback = tracker.getBestSourceLocation(exception);
        if (fallback != null && !isInternalFrame(extractRelativePath(tracker, type, fallback, virtualModules))) {
            return fallback;
        }
        for (PolyglotException.StackFrame frame : exception.getPolyglotStackTrace()) {
            if (!frame.isGuestFrame()) {
                continue;
            }
            SourceSection loc = frame.getSourceLocation();
            if (loc == null || loc.getSource() == null) {
                continue;
            }
            if (!isInternalFrame(extractRelativePath(tracker, type, loc, virtualModules))) {
                return loc;
            }
        }
        return fallback != null && script == null ? fallback : null;
    }

    private static Throwable primaryCause(Throwable throwable) {
        Throwable best = throwable;
        Set<Throwable> seen = ScriptDiagnostics.newCauseSet();
        for (Throwable current = throwable; current != null && seen.add(current); current = current.getCause()) {
            if (current instanceof NekoEsmLinkException) {
                return current;
            }
            if (current instanceof PolyglotException) {
                best = current;
            } else if (current.getMessage() != null && !current.getMessage().isBlank()) {
                best = current;
            }
        }
        return best;
    }

    private static String bestMessage(Throwable throwable) {
        if (throwable == null) {
            return "Unknown error";
        }
        String message = throwable.getMessage();
        if (message != null && !message.isBlank()) {
            return message;
        }
        return throwable.toString();
    }

    private static boolean isInternalFrame(String path) {
        if (path == null || path.isBlank()) {
            return true;
        }
        String normalized = path.replace('\\', '/');
        return normalized.contains("/nekojs/node/internal/")
                || normalized.contains("/nekojs/node/modules/")
                || normalized.startsWith("nekojs/node/internal/")
                || normalized.startsWith("nekojs/node/modules/")
                || normalized.startsWith("truffle:") && normalized.contains("/nekojs/node/");
    }

    private String firstGuestFrame(PolyglotException exception) {
        for (PolyglotException.StackFrame frame : exception.getPolyglotStackTrace()) {
            if (!frame.isGuestFrame()) {
                continue;
            }
            SourceSection loc = frame.getSourceLocation();
            if (loc == null || loc.getSource() == null) {
                continue;
            }
            String path = tracker.extractRelativePath(scriptType, loc.getSource(), virtualModules);
            if (isInternalFrame(path)) {
                continue;
            }
            SourceMapRegistry.OriginalPosition pos = executionPosition(classification,
                    sourceMaps.getMappedPosition(path, loc.getStartLine(), loc.getStartColumn()));
            String mappedPath = pos.path != null && !pos.path.isBlank() ? pos.path : path;
            String rootName = frame.getRootName();
            if (pos.name != null && !pos.name.isEmpty()) {
                rootName = pos.name;
            } else if (rootName == null || rootName.isEmpty() || rootName.equals(":program")) {
                rootName = "<module>";
            }
            return "堆栈: at " + rootName + " (" + mappedPath + ":" + pos.line + ")";
        }
        return "";
    }

    public String getFullDetailText() {
        StringBuilder sb = new StringBuilder();
        sb.append("环境: ").append(scriptType != null ? scriptType.name() : "未知").append("\n");
        sb.append("脚本: ").append(getDisplayPath()).append("\n");

        if (occurrenceCount > 1) {
            sb.append("频次: 连续发生了 ").append(occurrenceCount).append(" 次\n");
        }

        if (lineNumber != -1 && !sourceCodeSnippet.isEmpty()) {
            sb.append("\n>> 异常代码片段 (");
            if (originalSymbolName != null) {
                sb.append("于方法 `").append(originalSymbolName).append("` 行 ").append(lineNumber);
            } else {
                sb.append("行 ").append(lineNumber);
            }
            if (columnNumber > 0) {
                sb.append(", 列 ").append(columnNumber);
            }
            sb.append("):\n");
            sb.append(sourceCodeSnippet).append("\n");
        }

        sb.append("\n");
        PolyglotException polyglotException = ScriptDiagnostics.findPolyglot(rawException);
        if (polyglotException != null) {
            sb.append(tracker.getMappedStackTrace(polyglotException, scriptType, sourceMaps, virtualModules));
        } else {
            sb.append(getErrorMessage()).append("\n");
        }

        return sb.toString();
    }
}
