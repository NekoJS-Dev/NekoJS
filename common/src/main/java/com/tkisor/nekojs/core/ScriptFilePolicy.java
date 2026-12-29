package com.tkisor.nekojs.core;

import com.tkisor.nekojs.core.compiler.ScriptCompilerRegistry;
import com.tkisor.nekojs.core.plugin.NekoPluginRuntime;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class ScriptFilePolicy {
    private final ScriptCompilerRegistry compilers;

    private final Set<String> explicitExtensions;

    public ScriptFilePolicy(ScriptCompilerRegistry compilers) {
        this(compilers, Set.of());
    }

    public ScriptFilePolicy(ScriptCompilerRegistry compilers, Set<String> explicitExtensions) {
        this.compilers = compilers;
        this.explicitExtensions = Collections.unmodifiableSet(new LinkedHashSet<>(explicitExtensions));
    }

    public boolean isSupportedScriptFile(Path path) {
        if (path == null || path.getFileName() == null) return false;
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        if (name.endsWith(".d.ts")) return false;
        int dot = name.lastIndexOf('.');
        return dot >= 0 && (explicitExtensions.contains(name.substring(dot))
                || compilers.isSupportedScriptExtension(name.substring(dot)));
    }

    public List<String> supportedExtensionsInOrder() {
        var extensions = new LinkedHashSet<>(compilers.supportedExtensionsInOrder());
        extensions.addAll(explicitExtensions);
        return List.copyOf(extensions);
    }

    public List<String> candidateExtensionsWithJson() {
        List<String> extensions = new ArrayList<>(supportedExtensionsInOrder());
        extensions.add(".json");
        return extensions;
    }

    public static ScriptFilePolicy legacyRuntime() {
        return new ScriptFilePolicy(NekoPluginRuntime.activeScriptCompilers());
    }
}
