package com.tkisor.nekojs.command;

import com.tkisor.nekojs.core.fs.ScriptPathProvider;
import com.tkisor.nekojs.core.lifecycle.ReloadFailureReport;
import com.tkisor.nekojs.core.module.NekoModuleError;
import com.tkisor.nekojs.core.module.esm.NekoEsmLinkException;
import net.minecraft.network.chat.Component;

import java.nio.file.FileSystems;
import java.util.concurrent.CancellationException;

final class ReloadChatFeedback {
    private ReloadChatFeedback() {}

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
