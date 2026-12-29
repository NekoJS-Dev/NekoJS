package com.tkisor.nekojs.core.config;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public record SandboxConfig(
        boolean allowThreads,
        boolean allowReflection,
        boolean allowAsm,
        boolean allowFsWriteOutsideNekojs,
        boolean enableEsmAuthoring,
        boolean conciseScriptErrorLogs,
        boolean jsxAutomaticRuntime,
        boolean scriptMemberValidation,
        String packSyncMode,
        boolean packSyncAllowUnsigned,
        /// Enables native MixinJS startup integration only after an explicit engine opt-in.
        boolean mixinJsEnabled,
        Map<String, LanguagePipeline> languagePipelines,
        boolean localTypeChecking
) {
    public static final String PACK_SYNC_OFF = "off";
    public static final String PACK_SYNC_HASH_ONLY = "hashOnly";
    public static final String PACK_SYNC_ALL = "all";

    /// These are configuration choices only. The corresponding providers must be registered by plugins.
    public static final Map<String, String> DEFAULT_FRONTENDS = defaultFrontends();

    private static Map<String, String> defaultFrontends() {
        var ids = new LinkedHashMap<String, String>();
        for (String extension : List.of(".js", ".mjs", ".cjs")) ids.put(extension, "nekojs:javascript");
        for (String extension : List.of(".ts", ".mts", ".cts")) ids.put(extension, "nekojs:typescript");
        ids.put(".jsx", "nekojs:jsx");
        ids.put(".tsx", "nekojs:tsx");
        ids.put(".py", "nekojs:python");
        return Collections.unmodifiableMap(ids);
    }

    public SandboxConfig {
        var choices = new LinkedHashMap<String, LanguagePipeline>();
        DEFAULT_FRONTENDS.forEach((extension, id) -> choices.put(extension, new LanguagePipeline(id, null, null)));
        languagePipelines.forEach((extension, pipeline) -> {
            var id = DEFAULT_FRONTENDS.get(extension);
            choices.put(extension, pipeline.frontend() == null && id != null
                    ? new LanguagePipeline(id, pipeline.sourceChecks(), pipeline.outputChecks(), pipeline.probe())
                    : pipeline);
        });
        languagePipelines = Collections.unmodifiableMap(choices);
    }

    public SandboxConfig(
            boolean allowThreads, boolean allowReflection, boolean allowAsm, boolean allowFsWriteOutsideNekojs,
            boolean enableEsmAuthoring, boolean conciseScriptErrorLogs, boolean jsxAutomaticRuntime,
            boolean scriptMemberValidation, String packSyncMode, boolean packSyncAllowUnsigned,
            boolean mixinJsEnabled, Map<String, LanguagePipeline> languagePipelines
    ) {
        this(allowThreads, allowReflection, allowAsm, allowFsWriteOutsideNekojs, enableEsmAuthoring,
                conciseScriptErrorLogs, jsxAutomaticRuntime, scriptMemberValidation, packSyncMode,
                packSyncAllowUnsigned, mixinJsEnabled, languagePipelines, true);
    }

    /// Missing settings inherit the extension defaults. An empty check list disables that stage.
    public record LanguagePipeline(String frontend, List<String> sourceChecks, List<String> outputChecks,
                                   ProbeReference probe) {
        public LanguagePipeline {
            sourceChecks = sourceChecks == null ? null : List.copyOf(sourceChecks);
            outputChecks = outputChecks == null ? null : List.copyOf(outputChecks);
        }

        public LanguagePipeline(String frontend, List<String> sourceChecks, List<String> outputChecks) {
            this(frontend, sourceChecks, outputChecks, null);
        }
    }

    /** Identifies a Probe backend by its target language and backend name. */
    public record ProbeReference(String language, String backend) {}

    public SandboxConfig(
            boolean allowThreads, boolean allowReflection, boolean allowAsm, boolean allowFsWriteOutsideNekojs,
            boolean enableEsmAuthoring, boolean conciseScriptErrorLogs, boolean jsxAutomaticRuntime,
            boolean scriptMemberValidation, String packSyncMode, boolean packSyncAllowUnsigned,
            boolean mixinJsEnabled
    ) {
        this(allowThreads, allowReflection, allowAsm, allowFsWriteOutsideNekojs, enableEsmAuthoring,
                conciseScriptErrorLogs, jsxAutomaticRuntime, scriptMemberValidation, packSyncMode,
                packSyncAllowUnsigned, mixinJsEnabled, Map.of());
    }

    /// Retains pack sync settings while leaving MixinJS disabled by default.
    public SandboxConfig(
            boolean allowThreads, boolean allowReflection, boolean allowAsm, boolean allowFsWriteOutsideNekojs,
            boolean enableEsmAuthoring, boolean conciseScriptErrorLogs, boolean jsxAutomaticRuntime,
            boolean scriptMemberValidation, String packSyncMode, boolean packSyncAllowUnsigned
    ) {
        this(allowThreads, allowReflection, allowAsm, allowFsWriteOutsideNekojs, enableEsmAuthoring,
                conciseScriptErrorLogs, jsxAutomaticRuntime, scriptMemberValidation, packSyncMode,
                packSyncAllowUnsigned, false);
    }

    /// Disables pack sync and MixinJS by default.
    public SandboxConfig(
            boolean allowThreads, boolean allowReflection, boolean allowAsm, boolean allowFsWriteOutsideNekojs,
            boolean enableEsmAuthoring, boolean conciseScriptErrorLogs, boolean jsxAutomaticRuntime,
            boolean scriptMemberValidation
    ) {
        this(allowThreads, allowReflection, allowAsm, allowFsWriteOutsideNekojs, enableEsmAuthoring,
                conciseScriptErrorLogs, jsxAutomaticRuntime, scriptMemberValidation, PACK_SYNC_OFF, false, false);
    }

    public static SandboxConfig defaultConfig() {
        return new SandboxConfig(false, false, false, false, true, true, false, true);
    }

    public boolean packSyncEnabled() {
        return !PACK_SYNC_OFF.equalsIgnoreCase(packSyncMode);
    }

    public boolean anyUnsafeFeatureEnabled() {
        return allowThreads || allowReflection || allowFsWriteOutsideNekojs;
    }
}
