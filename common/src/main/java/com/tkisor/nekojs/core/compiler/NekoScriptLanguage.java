package com.tkisor.nekojs.core.compiler;

import com.tkisor.nekojs.api.compiler.IScriptCompiler;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/// Registered script language binding a language id and file extensions to an [IScriptCompiler].
public record NekoScriptLanguage(
        String id,
        Set<String> extensions,
        IScriptCompiler compiler
) {
    public NekoScriptLanguage {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("Script language id must not be blank");
        }
        if (compiler == null) {
            throw new IllegalArgumentException("Script language compiler must not be null");
        }
        var normalized = new LinkedHashSet<String>();
        if (extensions != null) {
            for (String extension : extensions) normalized.add(normalizeExtension(extension));
        }
        extensions = Collections.unmodifiableSet(normalized);
    }

    public static String normalizeExtension(String extension) {
        if (extension == null || extension.isBlank()) {
            throw new IllegalArgumentException("Script extension must not be blank");
        }
        String normalized = extension.toLowerCase(Locale.ROOT).trim();
        return normalized.startsWith(".") ? normalized : "." + normalized;
    }
}
