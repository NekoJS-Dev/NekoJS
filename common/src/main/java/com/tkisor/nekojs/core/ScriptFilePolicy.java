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
        if (isDeclaration(name)) return false;
        int dot = name.lastIndexOf('.');
        return dot >= 0 && (explicitExtensions.contains(name.substring(dot))
                || compilers.isSupportedScriptExtension(name.substring(dot)));
    }

    public static boolean isDeclaration(String fileName) {
        String name = fileName.toLowerCase(Locale.ROOT);
        return name.endsWith(".d.ts") || name.endsWith(".d.mts") || name.endsWith(".d.cts") || name.endsWith(".pyi");
    }

    public static boolean isDependencyPath(Path relativePath) {
        for (Path segment : relativePath) {
            if (segment.toString().equals("node_modules")) return true;
        }
        return false;
    }

    /// A relative JavaScript specifier in TypeScript can name the file that would
    /// have been emitted by tsc. Only consider registered, executable sources.
    public List<Path> sourceCandidates(Path importer, Path requested) {
        if (importer == null || importer.getFileName() == null) return List.of();
        String parent = importer.getFileName().toString().toLowerCase(Locale.ROOT);
        if (!(parent.endsWith(".ts") || parent.endsWith(".tsx")
                || parent.endsWith(".mts") || parent.endsWith(".cts"))) return List.of();
        return sourceCandidates(requested);
    }

    /// Only the corresponding executable TypeScript sources can supply a missing emitted file.
    public List<Path> sourceCandidates(Path requested) {
        if (requested == null || requested.getFileName() == null) return List.of();
        String name = requested.getFileName().toString();
        int dot = name.lastIndexOf('.');
        if (dot < 0) return List.of();
        List<String> candidates = switch (name.substring(dot).toLowerCase(Locale.ROOT)) {
            case ".js" -> List.of(".ts", ".tsx");
            case ".mjs" -> List.of(".mts");
            case ".cjs" -> List.of(".cts");
            default -> List.of();
        };
        String stem = name.substring(0, dot);
        return candidates.stream().map(ext -> requested.resolveSibling(stem + ext))
                .filter(this::isSupportedScriptFile).toList();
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
