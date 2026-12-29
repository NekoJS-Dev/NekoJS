package com.tkisor.nekojs.core.compiler;

import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.api.compiler.FrontendSemantics;
import com.tkisor.nekojs.api.compiler.IScriptCompiler;
import com.tkisor.nekojs.api.compiler.ScriptCompilerRegistrar;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static com.tkisor.nekojs.core.compiler.NekoScriptLanguage.normalizeExtension;

/// Registry mapping file extensions and language IDs to [IScriptCompiler] frontends.
public final class ScriptCompilerRegistry implements ScriptCompilerRegistrar {
    private static final Pattern FRONTEND_ID = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");
    private final List<Entry> registrations = new ArrayList<>();
    private final Map<String, Entry> frontends = new LinkedHashMap<>();
    private final Set<String> extraExtensions = new LinkedHashSet<>();
    private boolean frozen;
    private long revision;

    private ScriptCompilerRegistry() {}

    public static ScriptCompilerRegistry createRuntimeRegistry() {
        return new ScriptCompilerRegistry();
    }

    @Override
    public synchronized void register(IScriptCompiler compiler) {
        requireMutable();
        if (compiler != null) {
            append(new Entry(null, compiler, null));
        }
    }

    @Override
    public synchronized void register(String extension, IScriptCompiler compiler) {
        requireMutable();
        append(new Entry(unnamed(normalizeExtension(extension), compiler), null));
    }

    private static NekoScriptLanguage unnamed(String dotted, IScriptCompiler compiler) {
        return new NekoScriptLanguage("unnamed:" + dotted.substring(1), Set.of(dotted), compiler);
    }

    public synchronized void register(NekoScriptLanguage language) {
        requireMutable();
        if (language == null) return;
        append(new Entry(language, null));
    }

    /// Registers a named frontend once in both the selectable catalog and automatic lookup.
    public synchronized void registerFrontend(String id, String implementationRevision,
                                              NekoScriptLanguage language, FrontendSemantics semantics) {
        if (frozen) {
            throw new IllegalStateException("[NEKO-1026] Frontend registration rejected after freeze: " + id);
        }
        if (id == null || !FRONTEND_ID.matcher(id).matches()) {
            throw new IllegalArgumentException("[NEKO-1026] Invalid frontend identifier: " + id);
        }
        if (frontends.containsKey(id)) {
            throw new IllegalArgumentException("[NEKO-1026] Duplicate frontend identifier: " + id);
        }
        if (language == null || semantics == null || implementationRevision == null || implementationRevision.isBlank()) {
            throw new IllegalArgumentException("[NEKO-1026] Frontend registration requires an implementation, revision and semantics: " + id);
        }
        if (language.extensions().isEmpty() || language.extensions().contains(".")) {
            throw new IllegalArgumentException("[NEKO-1026] Frontend registration requires supported extensions: " + id);
        }
        var descriptor = new FrontendDescriptor(id, language.id(), language.extensions(), implementationRevision, semantics);
        var entry = new Entry(language, descriptor);
        frontends.put(id, entry);
        append(entry);
    }

    /// Registers a named compiler frontend in both the selectable catalog and automatic lookup.
    @Override
    public synchronized void registerFrontend(String id, String implementationRevision, String languageId,
                                              Set<String> extensions, IScriptCompiler compiler,
                                              FrontendSemantics semantics) {
        if (frozen) {
            throw new IllegalStateException("[NEKO-1026] Frontend registration rejected after freeze: " + id);
        }
        if (languageId == null || languageId.isBlank() || extensions == null || compiler == null) {
            throw new IllegalArgumentException(
                    "[NEKO-1026] Frontend registration requires an implementation, revision and semantics: " + id);
        }
        registerFrontend(id, implementationRevision, new NekoScriptLanguage(languageId, extensions, compiler), semantics);
    }

    private void append(Entry entry) {
        registrations.add(entry);
        revision++;
    }

    @Override
    public synchronized void registerLanguage(String id, Set<String> extensions, IScriptCompiler compiler) {
        register(new NekoScriptLanguage(id, extensions, compiler));
    }

    @Override
    public synchronized void replaceLanguage(String id, Set<String> extensions, IScriptCompiler compiler) {
        replaceLanguage(new NekoScriptLanguage(id, extensions, compiler));
    }

    public synchronized void replaceLanguage(NekoScriptLanguage replacement) {
        requireMutable();
        registrations.removeIf(entry -> entry.hasLanguageId(replacement.id()));
        append(new Entry(replacement, null));
    }

    @Override
    public synchronized void registerExtension(String extension) {
        requireMutable();
        extraExtensions.add(normalizeExtension(extension));
        revision++;
    }

    /// Captures the most recently registered match and the registry revision under one lock.
    /// Preparation must never pair a compiler read from one registry state with a revision
    /// from a later replacement of that compiler.
    public synchronized Capture capture(String extension) {
        return capture(extension, null);
    }

    /// Captures an exact named frontend when requested; a rejected selection never falls back.
    public synchronized Capture capture(String extension, String frontendId) {
        String dotted = normalizeExtension(extension);
        if (frontendId != null) {
            Entry selected = frontends.get(frontendId);
            if (selected == null || !selected.frontend().extensions().contains(dotted)) {
                List<String> available = frontends.values().stream().map(Entry::frontend)
                        .filter(frontend -> frontend.extensions().contains(dotted))
                        .map(FrontendDescriptor::id).sorted().toList();
                String reason = selected == null ? "is not registered" : "does not support the extension";
                throw new IllegalArgumentException("[NEKO-1027] Frontend selection rejected for " + dotted
                        + ": " + frontendId + " " + reason + "; available frontends: " + available);
            }
            return selected.capture(dotted, revision);
        }
        Entry entry = findAutomatic(dotted);
        return entry == null ? new Capture(null, revision, null) : entry.capture(dotted, revision);
    }

    private Entry findAutomatic(String dotted) {
        String bare = dotted.substring(1);
        for (int i = registrations.size() - 1; i >= 0; i--) {
            Entry entry = registrations.get(i);
            if (entry.matchesExtension(dotted, bare)) {
                return entry;
            }
        }
        return null;
    }

    /// Returns an immutable snapshot of the named frontend catalog.
    public synchronized List<FrontendDescriptor> frontends() {
        return frontends.values().stream().map(Entry::frontend).toList();
    }

    public synchronized Set<String> supportedExtensions() {
        return Set.copyOf(registeredExtensionsInOrder());
    }

    public synchronized List<String> supportedExtensionsInOrder() {
        return registeredExtensionsInOrder();
    }

    public synchronized boolean isSupportedScriptExtension(String extension) {
        String normalized = normalizeExtension(extension);
        return findAutomatic(normalized) != null
                || registeredExtensionsInOrder().contains(normalized);
    }

    public boolean isSupportedScriptFile(Path path) {
        if (path == null || path.getFileName() == null) {
            return false;
        }
        String fileName = path.getFileName().toString();
        int dotIndex = fileName.lastIndexOf('.');
        return dotIndex >= 0 && isSupportedScriptExtension(fileName.substring(dotIndex));
    }

    public synchronized void freeze() {
        frozen = true;
    }

    public synchronized boolean frozen() {
        return frozen;
    }

    /// Monotonic registration identity used to validate captured preparation bindings.
    public synchronized long revision() {
        return revision;
    }

    private List<String> registeredExtensionsInOrder() {
        LinkedHashSet<String> extensions = new LinkedHashSet<>();
        extensions.addAll(extraExtensions);
        for (Entry entry : registrations) {
            if (entry.language() != null) extensions.addAll(entry.language().extensions());
        }
        return List.copyOf(extensions);
    }

    private void requireMutable() {
        if (frozen) {
            throw new IllegalStateException("Script compiler registry is frozen after plugin bootstrap");
        }
    }

    private record Entry(NekoScriptLanguage language, IScriptCompiler compiler, FrontendDescriptor frontend) {
        Entry(NekoScriptLanguage language, FrontendDescriptor frontend) {
            this(language, language.compiler(), frontend);
        }

        Capture capture(String extension, long revision) {
            return new Capture(language != null ? language : unnamed(extension, compiler), revision, frontend);
        }

        boolean matchesExtension(String dotted, String bare) {
            if (language != null && !language.extensions().isEmpty()) {
                return language.extensions().contains(dotted);
            }
            return compiler.canCompile(dotted) || compiler.canCompile(bare);
        }

        boolean hasLanguageId(String id) {
            return language != null && language.id().equals(id);
        }
    }

    /// A resolved binding and its registry revision. Unknown extensions have no language.
    public record Capture(NekoScriptLanguage language, long revision, FrontendDescriptor frontend) {
        public boolean reusable() {
            return frontend != null && frontend.semantics().cachePolicy() == FrontendSemantics.CachePolicy.REUSABLE;
        }

        /// Host resources use the same options contract and compiler as their selected extension.
        public String compileResource(Path file, String source, CompileOptions.Purpose purpose) {
            return compileResource(file, source, CompileOptions.builtin(purpose));
        }

        public String compileResource(Path file, String source, CompileOptions options) {
            if (language == null) {
                throw new IllegalStateException("[NEKO-1033] No frontend selected for " + file);
            }
            if (options.purpose() == CompileOptions.Purpose.USER_MODULE) {
                throw new IllegalArgumentException("User modules require the preparation pipeline");
            }
            try {
                return compiler().compile(file, source, options).code();
            } catch (Exception failure) {
                String id = frontend == null ? language.id() : frontend.id();
                throw new IllegalStateException("[NEKO-1033] " + id + " failed to compile " + file
                        + " for " + options.purpose() + ": " + failure.getMessage(), failure);
            }
        }

        public IScriptCompiler compiler() {
            return language == null ? null : language.compiler();
        }
    }
}
