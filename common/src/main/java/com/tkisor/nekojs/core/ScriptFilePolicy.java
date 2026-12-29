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

    /// A relative JavaScript specifier in TypeScript can name the file that would
    /// have been emitted by tsc. Only consider registered, executable sources.
    public List<Path> sourceCandidates(Path importer, Path requested) {
        if (importer == null || importer.getFileName() == null || requested.getFileName() == null) return List.of();
        String parent = importer.getFileName().toString().toLowerCase(Locale.ROOT);
        String name = requested.getFileName().toString();
        if (!(parent.endsWith(".ts") || parent.endsWith(".tsx"))
                || !name.toLowerCase(Locale.ROOT).endsWith(".js")) return List.of();
        String stem = name.substring(0, name.length() - 3);
        return List.of(requested.resolveSibling(stem + ".ts"), requested.resolveSibling(stem + ".tsx"))
                .stream().filter(this::isSupportedScriptFile).toList();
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
