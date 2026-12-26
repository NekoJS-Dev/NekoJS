package com.tkisor.nekojs.command;

import com.tkisor.nekojs.core.fs.ScriptPathProvider;
import com.tkisor.nekojs.core.lifecycle.NekoRuntimeRoot;
import com.tkisor.nekojs.core.lifecycle.ReloadFailureReport;
import com.tkisor.nekojs.core.module.NekoModuleError;
import com.tkisor.nekojs.core.module.esm.NekoEsmLinkException;
import net.minecraft.network.chat.Component;

import java.nio.file.FileSystems;
import java.util.concurrent.CancellationException;

final class ReloadChatFeedback {
    private ReloadChatFeedback() {}

    enum PostReloadStage {
        PACK_SELECTION("pack data selection", "nekojs.command.reload.pack_selection_failed"),
        RECIPE_REPLAY("recipe replay", "nekojs.command.reload.recipe_replay_failed"),
        PROCESSING("recipe/pack processing", "nekojs.command.reload.processing_failed");

        final String description;
        private final String key;

        PostReloadStage(String description, String key) {
            this.description = description;
            this.key = key;
        }

        Component reason() {
            return Component.translatable(key);
        }
    }

    /// A native resource reload can commit another SERVER generation before its callbacks finish.
    /// Preserve warnings from the initial commit when reporting the final active generation.
    static NekoRuntimeRoot.ReloadResult afterResourceReload(NekoRuntimeRoot.ReloadResult initial, long activeGeneration) {
        if (activeGeneration <= initial.generation()) return initial;
        return new NekoRuntimeRoot.ReloadResult(initial.type(), initial.success(), initial.error(), activeGeneration,
                initial.phase(), initial.sourceLocation(), initial.fileResult(), initial.cleanupFailures());
    }

    static Component packReplayFailure() {
        return Component.translatableWithFallback("nekojs.command.packs.post_reload_failed",
                "Packages committed, but post-reload application failed: %s",
                Component.translatableWithFallback(PostReloadStage.RECIPE_REPLAY.key, "Recipe replay failed or did not run."));
    }

    static Component postFailure(NekoRuntimeRoot.ReloadResult result, PostReloadStage stage) {
        Component reason = stage.reason();
        if (!result.cleanupFailures().isEmpty()) {
            reason = reason.copy().append(" ").append(cleanupReason(result));
        }
        return Component.translatable("nekojs.command.reload.committed_with_failure",
                result.type().name, result.generation(), reason);
    }

    static Component cleanupWarning(NekoRuntimeRoot.ReloadResult result) {
        return Component.translatable("nekojs.command.reload.committed_with_failure",
                result.type().name, result.generation(), cleanupReason(result));
    }

    private static Component cleanupReason(NekoRuntimeRoot.ReloadResult result) {
        return Component.translatable("nekojs.command.reload.cleanup_failed", result.cleanupFailures().size());
    }

    /// Use authored coordinates only. Exception messages can contain absolute paths.
    static Component failure(ReloadFailureReport report, boolean isolated) {
        NekoModuleError module = report.error() instanceof NekoModuleError error ? error : null;
        String key = "nekojs.command.reload.failed";
        if (report.error() instanceof CancellationException || report.domain().equals("close-preempted")
                || report.domain().equals("candidate-killed")) {
            key = "nekojs.command.reload.cancelled";
        } else if (module != null && module.stage() == NekoModuleError.Stage.PREPARE
                && module.getCause() instanceof NekoEsmLinkException) {
            key = "nekojs.command.reload.syntax";
        }
        Component outcome = Component.translatable(isolated
                ? "nekojs.command.reload.isolated" : "nekojs.command.reload.unchanged");
        return Component.translatable(key, location(report, module), outcome);
    }

    private static String location(ReloadFailureReport report, NekoModuleError module) {
        String path = module == null ? null : authoredPath(module.sourcePath());
        if (path != null) {
            if (module.sourceLine() <= 0) return path;
            return path + ":" + module.sourceLine() + (module.sourceColumn() > 0 ? ":" + module.sourceColumn() : "");
        }
        String source = report.sourceLocation();
        if (source != null && source.startsWith(report.type().name + "/")) {
            source = report.type().scriptsDirectoryName() + source.substring(report.type().name.length());
        }
        String entry = authoredPath(source);
        return entry == null ? report.type().name : entry;
    }

    private static String authoredPath(String source) {
        String path = ScriptPathProvider.authoredPathText(source, FileSystems.getDefault());
        if (path == null || !path.matches("[\\p{L}\\p{M}\\p{N} _./-]+")) return null;
        for (String part : path.split("/")) {
            if (part.equals(".") || part.equals("..")) return null;
        }
        return path;
    }
}
