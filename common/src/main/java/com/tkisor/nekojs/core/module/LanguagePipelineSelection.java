package com.tkisor.nekojs.core.module;

import com.tkisor.nekojs.api.compiler.FrontendSemantics;
import com.tkisor.nekojs.api.preflight.ScriptPreflight.Descriptor;
import com.tkisor.nekojs.api.preflight.ScriptPreflight.Scope;
import com.tkisor.nekojs.api.preflight.ScriptPreflight.Stage;
import com.tkisor.nekojs.core.compiler.FrontendDescriptor;
import com.tkisor.nekojs.core.compiler.NekoScriptLanguage;
import com.tkisor.nekojs.core.compiler.ScriptCompilerRegistry;
import com.tkisor.nekojs.core.config.EngineConfigException;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.plugin.ScriptCompilersPoint;
import com.tkisor.nekojs.core.preflight.BuiltinJavaScriptPreflight;
import com.tkisor.nekojs.core.preflight.ScriptPreflightCatalog;

import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/// The same extension selection is used by module preparation, bundled resources and Probe.
public final class LanguagePipelineSelection {
    private final ScriptCompilerRegistry compilers;
    private final ScriptPreflightCatalog checks;
    private final Map<String, Effective> configured;
    private final SandboxConfig config;
    private final Path path;

    private LanguagePipelineSelection(Path path, SandboxConfig config, ScriptCompilerRegistry compilers,
                                      ScriptPreflightCatalog checks, boolean validateAll) {
        this.path = path;
        this.compilers = compilers;
        this.checks = checks;
        this.config = config;
        var selections = new LinkedHashMap<String, Effective>();
        if (validateAll) {
            config.languagePipelines().forEach((extension, setting) -> selections.put(extension, select(extension, setting)));
        }
        configured = Collections.unmodifiableMap(selections);
    }

    /// Validate configured IDs after plugin collection and before script discovery.
    public static LanguagePipelineSelection resolve(Path path, SandboxConfig config,
                                                     ScriptCompilerRegistry compilers, ScriptPreflightCatalog checks) {
        if (!compilers.frozen()) {
            throw new IllegalStateException("[NEKO-1030] Cannot resolve pipelines before frontend registration is frozen: " + path);
        }
        return new LanguagePipelineSelection(path, config, compilers, checks, true);
    }

    /// For offline tools with no loader or game configuration.
    public static LanguagePipelineSelection bundled() {
        return standalone(ScriptCompilersPoint.bundled(), SandboxConfig.defaultConfig());
    }

    /// Standalone hosts may have only a subset of the plugins. Resolve on demand against the current revision.
    public static LanguagePipelineSelection standalone(ScriptCompilerRegistry compilers, SandboxConfig config) {
        var collector = new ScriptPreflightCatalog.Collector();
        collector.register(BuiltinJavaScriptPreflight.INSTANCE);
        return new LanguagePipelineSelection(Path.of("engine.toml"), config, compilers, collector.freeze(), false);
    }

    private Effective select(String extension, SandboxConfig.LanguagePipeline setting) {
        ScriptCompilerRegistry.Capture capture;
        try {
            capture = compilers.capture(extension, setting.frontend());
        } catch (RuntimeException failure) {
            throw new EngineConfigException(path, "Frontend selection failed for " + extension
                    + ": " + failure.getMessage(), failure);
        }
        if (".json".equals(extension) || capture.language() == null) {
            throw new EngineConfigException(path, "No executable frontend for " + extension
                    + "; available extensions: " + compilers.supportedExtensionsInOrder());
        }
        var semantics = capture.frontend() == null ? null : capture.frontend().semantics();
        var defaults = defaults(capture, checks);
        var source = resolveChecks(path, extension, Stage.SOURCE, setting.sourceChecks(), semantics, defaults.source(), checks);
        var output = resolveChecks(path, extension, Stage.OUTPUT, setting.outputChecks(), semantics, defaults.output(), checks);
        return new Effective(capture, new Checks(source, output));
    }

    private static List<Descriptor> resolveChecks(Path path, String extension, Stage stage, List<String> requested,
                                                   FrontendSemantics semantics, List<Descriptor> defaults,
                                                   ScriptPreflightCatalog catalog) {
        if (requested == null) {
            // No default checker can consume a declared non-JavaScript artifact.
            if (stage == Stage.OUTPUT && semantics != null && !FrontendSemantics.JAVASCRIPT_OUTPUT.equals(semantics.output())) {
                return List.of();
            }
            return defaults;
        }
        return requested.stream().map(id -> {
            var candidate = catalog.find(id).orElse(null);
            if (candidate == null || !compatible(candidate, stage, semantics)) {
                var available = catalog.descriptors().values().stream()
                        .filter(descriptor -> compatible(descriptor, stage, semantics)).map(Descriptor::id).sorted().toList();
                throw new EngineConfigException(path, "Check selection rejected for " + extension + " " + stage
                        + ": " + id + (candidate == null ? " is not registered" : " is incompatible with " + semantics)
                        + "; compatible checks: " + available);
            }
            return candidate;
        }).toList();
    }

    private static boolean compatible(Descriptor descriptor, Stage stage, FrontendSemantics semantics) {
        if (semantics == null) return false;
        var input = stage == Stage.SOURCE ? semantics.source() : semantics.output();
        return descriptor.supports(stage, Scope.FULL, input, semantics.capabilities())
                && descriptor.supports(stage, Scope.BINDINGS_ONLY, input, semantics.capabilities());
    }

    Effective capture(String extension) {
        var selection = configured.get(extension);
        if (selection != null) return selection;
        var setting = config.languagePipelines().get(extension);
        if (setting != null) return select(extension, setting);
        var capture = compilers.capture(extension);
        return new Effective(capture, defaults(capture, checks));
    }

    public ScriptCompilerRegistry.Capture frontend(String extension) {
        var selected = capture(NekoScriptLanguage.normalizeExtension(extension)).capture();
        if (selected.compiler() == null) throw new EngineConfigException(path, "No compiler for " + extension);
        return selected;
    }

    SandboxConfig config() {
        return config;
    }

    ScriptCompilerRegistry compilers() {
        return compilers;
    }

    private static Checks defaults(ScriptCompilerRegistry.Capture capture, ScriptPreflightCatalog catalog) {
        var builtin = catalog.find(BuiltinJavaScriptPreflight.ID).orElse(null);
        if (builtin == null) return Checks.NONE;
        var frontend = capture.frontend();
        var semantics = frontend == null ? null : frontend.semantics();
        if (semantics != null && compatible(builtin, Stage.SOURCE, semantics)) {
            return new Checks(List.of(builtin), List.of());
        }
        return semantics == null || compatible(builtin, Stage.OUTPUT, semantics)
                ? new Checks(List.of(), List.of(builtin)) : Checks.NONE;
    }

    /// Only validated selections augment automatic discovery.
    public Set<String> configuredExtensions() {
        return configured.keySet();
    }

    /// Frontend descriptors frozen at startup, including the defaults.
    public Map<String, FrontendDescriptor> configuredFrontends() {
        var result = new LinkedHashMap<String, FrontendDescriptor>();
        configured.forEach((extension, effective) -> {
            var frontend = effective.capture().frontend();
            if (frontend != null) result.put(extension, frontend);
        });
        return Collections.unmodifiableMap(result);
    }

    ScriptPreflightCatalog checks() {
        return checks;
    }

    record Effective(ScriptCompilerRegistry.Capture capture, Checks checks) {}

    record Checks(List<Descriptor> source, List<Descriptor> output) {
        static final Checks NONE = new Checks(List.of(), List.of());
    }
}
