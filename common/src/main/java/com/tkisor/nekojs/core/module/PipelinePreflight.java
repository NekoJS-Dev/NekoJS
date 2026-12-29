package com.tkisor.nekojs.core.module;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.compiler.FrontendSemantics;
import com.tkisor.nekojs.api.event.ScriptBindingSchema;
import com.tkisor.nekojs.api.preflight.ScriptPreflight.Position;
import com.tkisor.nekojs.api.preflight.ScriptPreflight.Scope;
import com.tkisor.nekojs.api.preflight.ScriptPreflight.Stage;
import com.tkisor.nekojs.api.preflight.ScriptPreflight;
import com.tkisor.nekojs.core.error.SourceMapRegistry;
import com.tkisor.nekojs.core.fs.ScriptPathProvider;
import com.tkisor.nekojs.core.module.esm.NekoEsmDiagnostic;
import com.tkisor.nekojs.core.module.esm.NekoEsmLinkException;
import com.tkisor.nekojs.core.module.esm.NekoEsmSpan;
import com.tkisor.nekojs.core.preflight.BuiltinJavaScriptPreflight;
import com.tkisor.nekojs.core.preflight.ScriptPreflightRunner.Origin;
import com.tkisor.nekojs.core.preflight.ScriptPreflightRunner.Report;
import com.tkisor.nekojs.core.preflight.ScriptPreflightRunner;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Dispatches preflight and bridges its findings to the current generation's diagnostic sink. */
final class PipelinePreflight {
    private final ScriptPreflightRunner runner;
    private final Path root;

    PipelinePreflight(LanguagePipelineSelection selection, SourceMapRegistry sourceMaps) {
        runner = new ScriptPreflightRunner(selection.checks(), sourceMaps);
        root = sourceMaps.root();
    }

    List<Report> check(Path file, ScriptType type, NekoModulePipeline.LanguageBinding binding,
                       Stage stage, Scope scope, String source, String map, ScriptBindingSchema.View schema)
            throws NekoModuleError {
        var checks = stage == Stage.SOURCE ? binding.checks().source() : binding.checks().output();
        if (checks.isEmpty()) return List.of();
        var frontend = binding.capture().frontend();
        var semantics = frontend == null ? null : frontend.semantics();
        var input = semantics != null
                ? (stage == Stage.SOURCE ? semantics.source() : semantics.output())
                : stage == Stage.SOURCE
                        ? FrontendSemantics.JAVASCRIPT_SOURCE : FrontendSemantics.JAVASCRIPT_OUTPUT;
        var request = new ScriptPreflight.Request(file, type,
                frontend == null ? null : frontend.id(), stage, scope, input,
                semantics == null ? Set.of() : semantics.capabilities(), source, map, schema.schemas(), schema.globals());
        var findings = new ArrayList<Report>();
        for (var check : checks) {
            try {
                findings.addAll(runner.run(check.id(), request));
            } catch (ScriptPreflightRunner.ProviderFailure failure) {
                throw NekoModuleError.prepare(NekoModuleError.displayPath(file), binding.identity().languageId(),
                        binding.identity().requestedMode(), failure.getMessage(), failure);
            }
        }
        return findings;
    }

    static List<Report> compilerFindings(NekoModulePipeline.LanguageBinding binding, NekoPreparedModule prepared) {
        if (prepared.compilerFindings().isEmpty()) return List.of();
        var frontend = binding.capture().frontend();
        String provider = frontend == null ? binding.identity().languageId() : frontend.id();
        String revision = frontend == null ? Long.toString(binding.capture().revision()) : frontend.implementationRevision();
        return prepared.compilerFindings().stream().map(finding -> {
            var at = finding.position();
            var diagnostic = new ScriptPreflight.Diagnostic(finding.code(), ScriptPreflight.Severity.WARNING,
                    "[" + finding.code() + "] " + finding.message() + " (" + provider + "@" + revision + ")",
                    new Position(at.line() + 1, at.column() + 1, at.offset()), finding.kind());
            return new Report(Origin.COMPILER, provider, revision, Stage.SOURCE, Scope.FULL, diagnostic, null);
        }).toList();
    }

    void publish(Path file, ScriptType type, ScriptBindingSchema.View schema, List<Report> reports) {
        // The batch contains only this operation's findings. Never suppress a later entry recheck.
        Set<Finding> published = new HashSet<>();
        for (Report report : reports) {
            var diagnostic = report.diagnostic();
            var mapped = report.authoredPosition();
            var position = mapped != null ? mapped.position()
                    : report.stage() == Stage.SOURCE ? diagnostic.position() : null;
            var path = mapped == null ? file : resolvePath(mapped.path(), file);
            var key = new Finding(report.origin(), report.providerId(), report.providerRevision(), report.stage(), diagnostic.code(),
                    diagnostic.dedupKey(), diagnostic.message(), diagnostic.severity(), path,
                    position == null ? -1 : position.line(), position == null ? -1 : position.column(),
                    diagnostic.position() == null ? -1 : diagnostic.position().offset());
            if (!published.add(key)) continue;
            boolean direct = report.origin() == Origin.COMPILER || BuiltinJavaScriptPreflight.ID.equals(report.providerId());
            String kind = direct ? diagnostic.dedupKey()
                    : "preflight " + report.providerId() + " " + report.stage() + " " + diagnostic.code();
            String message = direct ? diagnostic.message() : "[NEKO-1031] " + diagnostic.severity()
                    + " from " + report.providerId() + "@" + report.providerRevision()
                    + " (" + report.stage() + "/" + report.scope() + ", " + diagnostic.code() + "): " + diagnostic.message();
            schema.report(type, kind, asDiagnostic(path, position, message));
        }
    }

    private Path resolvePath(String text, Path fallback) {
        try {
            Path path = Path.of(text);
            return path.isAbsolute() ? path.normalize() : root.resolve(path).normalize();
        } catch (InvalidPathException ignored) {
            return fallback;
        }
    }

    static ScriptType scriptType(Path file, ScriptType sessionType) {
        return sessionType != null ? sessionType : ScriptPathProvider.typeOf(file);
    }

    private static Throwable asDiagnostic(Path file, Position position, String message) {
        if (position == null) return new NekoEsmLinkException(new NekoEsmDiagnostic(file, null, -1, -1, message));
        // Source coordinates retain the original UTF-16 offset; a mapped point may only have line/column.
        var span = position.offset() < 0 ? new NekoEsmSpan(0, 0)
                : new NekoEsmSpan(position.offset(), position.offset());
        return new NekoEsmLinkException(new NekoEsmDiagnostic(file, span, position.line(), position.column(), message));
    }

    void close() throws ScriptPreflightRunner.ProviderFailure {
        runner.close();
    }

    private record Finding(Origin origin, String provider, String revision, Stage stage, String code, String dedupKey,
                           String message, ScriptPreflight.Severity severity,
                           Path path, int line, int column, int inputOffset) {}
}
