package com.tkisor.nekojs.core.compiler;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.api.JavaMemberIndex;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.event.ScriptBindingSchema;
import com.tkisor.nekojs.api.event.ScriptErrorReporter;
import com.tkisor.nekojs.core.fs.ScriptPathProvider;
import com.tkisor.nekojs.core.module.esm.NekoEsmDiagnostic;
import com.tkisor.nekojs.core.module.esm.NekoEsmLinkException;
import com.tkisor.nekojs.core.module.esm.NekoEsmSpan;

import java.nio.file.Path;
import java.util.Set;
import java.util.StringJoiner;

/** Shared diagnostic reporting and formatting helpers for preflight source validators. */
final class SourceValidationReporter {

    private SourceValidationReporter() {}

    static String classNames(Set<Class<?>> classes) {
        StringJoiner joiner = new StringJoiner("/");
        for (Class<?> cls : classes) joiner.add(cls.getSimpleName());
        return joiner.toString();
    }

    static String suggestion(Set<String> candidates, String member, String prefix) {
        String suggest = JavaMemberIndex.suggestMember(candidates, member);
        return suggest != null ? prefix + "Did you mean '" + suggest + "'?" : "";
    }

    static void report(Path file, String source, int offset, int length,
                       String msg, String reportTag, ScriptBindingSchema.View view,
                       String failureLogMessage) {
        try {
            int[] lc = NekoSourceLexerBase.lineColumn(source, offset);
            ScriptType type = file == null ? null : ScriptPathProvider.typeOf(file.normalize());
            NekoEsmLinkException error = new NekoEsmLinkException(new NekoEsmDiagnostic(
                    file, new NekoEsmSpan(offset, offset + length), lc[0], lc[1], msg));
            if (view == null) {
                ScriptErrorReporter.recordCallbackError(type, reportTag, error);
            } else {
                view.report(type, reportTag, error);
            }
        } catch (Exception ignored) {
            NekoJS.LOGGER.warn(failureLogMessage, ignored);
        }
    }
}
