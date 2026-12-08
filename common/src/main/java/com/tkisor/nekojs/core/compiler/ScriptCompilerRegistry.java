package com.tkisor.nekojs.core.compiler;

import com.tkisor.nekojs.api.compiler.FrontendSemantics;
import com.tkisor.nekojs.api.compiler.IScriptCompiler;
import com.tkisor.nekojs.api.compiler.ScriptCompilerRegistrar;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/// Registry mapping file extensions and language IDs to [IScriptCompiler] frontends.
public final class ScriptCompilerRegistry implements ScriptCompilerRegistrar {
    private static final List<String> NATIVE_EXTENSIONS_IN_ORDER = List.of(".js", ".mjs", ".cjs");
    private static final Set<String> NATIVE_EXTENSIONS = Set.copyOf(NATIVE_EXTENSIONS_IN_ORDER);

    private static final Pattern FRONTEND_ID = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");
    private static final String NATIVE_FRONTEND_ID = "nekojs:javascript";
    private static final Candidate NATIVE_FALLBACK = new Candidate(
            NekoBuiltinCompilers.JAVASCRIPT_LANGUAGE,
            new FrontendDescriptor(NATIVE_FRONTEND_ID, "javascript", NATIVE_EXTENSIONS, "1",
                    new FrontendSemantics(FrontendSemantics.JAVASCRIPT_SOURCE, FrontendSemantics.JAVASCRIPT_OUTPUT,
                            Set.of(FrontendSemantics.TYPESCRIPT_AUTHORING))));

    public static final ScriptCompilerRegistry INSTANCE = createRuntimeRegistry();

    private static volatile ScriptCompilerRegistry current = INSTANCE;

    private final List<AutomaticEntry> registrations = new ArrayList<>();
    // The native fallback remains outside the automatic registration order.
    private final Map<String, Candidate> frontends = new LinkedHashMap<>(Map.of(NATIVE_FRONTEND_ID, NATIVE_FALLBACK));
    private final Set<String> extraExtensions = new LinkedHashSet<>();
    private boolean frozen;
    private long revision;

    private ScriptCompilerRegistry() {}

    public static ScriptCompilerRegistry createRuntimeRegistry() {
        return new ScriptCompilerRegistry();
    }

    public static ScriptCompilerRegistry current() {
        return current;
    }

    public static void useRuntime(ScriptCompilerRegistry registry) {
        current = registry == null ? INSTANCE : registry;
    }

    @Override
    public synchronized void register(IScriptCompiler compiler) {
        requireMutable();
        if (compiler != null) {
            append(new AutomaticEntry(null, compiler, null));
        }
    }

    @Override
    public synchronized void register(String extension, IScriptCompiler compiler) {
        requireMutable();
        extraExtensions.add(normalizeExtension(extension));
        register(compiler);
    }

    public synchronized void register(NekoScriptLanguage language) {
        requireMutable();
        if (language == null) return;
        NekoScriptLanguage normalized = normalizedLanguage(language);
        append(new AutomaticEntry(normalized, normalized.compiler(), null));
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
        NekoScriptLanguage normalized = normalizedLanguage(language);
        if (normalized.extensions().isEmpty() || normalized.extensions().contains(".")) {
            throw new IllegalArgumentException("[NEKO-1026] Frontend registration requires supported extensions: " + id);
        }
        Candidate candidate = new Candidate(normalized,
                new FrontendDescriptor(id, normalized.id(), normalized.extensions(), implementationRevision, semantics));
        frontends.put(id, candidate);
        append(new AutomaticEntry(normalized, normalized.compiler(), candidate.frontend()));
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

    private void append(AutomaticEntry entry) {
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
        NekoScriptLanguage normalizedReplacement = normalizedLanguage(replacement);
        registrations.removeIf(entry -> entry.hasLanguageId(normalizedReplacement.id()));
        append(new AutomaticEntry(normalizedReplacement, normalizedReplacement.compiler(), null));
    }

    @Override
    public synchronized void registerExtension(String extension) {
        requireMutable();
        extraExtensions.add(normalizeExtension(extension));
        revision++;
    }

    /// Returns the compiler for an extension.
    ///
    /// **The search runs backwards and the last registration wins:** the list is walked from the
    /// newest registration down, and the first compiler that claims the extension wins. A plugin
    /// registered later can therefore override a built-in compiler with a plain `register` call,
    /// without [#replaceLanguage]. Registration order follows plugin priority, where a higher
    /// number registers first, so a plugin that overrides a built-in usually needs a **lower**
    /// priority than the built-in, or should call `replaceLanguage` to replace it explicitly and
    /// drop the ordering dependency. At equal priority, entries are ordered by implementation class FQN and then
    /// by owner id (see `NekoJSBasePluginManager.ORDER`); that order is fixed on one classpath
    /// but depends on your class names, so do not rely on it.
    public synchronized IScriptCompiler getCompiler(String extension) {
        AutomaticEntry entry = findAutomatic(normalizeExtension(extension));
        return entry == null ? null : entry.compiler();
    }

    /// Captures the language choice and registry revision under one registry lock.
    /// Preparation must never pair a compiler read from one registry state with a revision
    /// from a later replacement of that compiler.
    public synchronized Capture capture(String extension) {
        return capture(extension, null);
    }

    /// Captures an exact named frontend when requested; a rejected selection never falls back.
    public synchronized Capture capture(String extension, String frontendId) {
        String dotted = normalizeExtension(extension);
        if (frontendId != null) {
            Candidate selected = frontends.get(frontendId);
            if (selected == null || !selected.frontend().extensions().contains(dotted)) {
                List<String> available = frontends.values().stream().map(Candidate::frontend)
                        .filter(frontend -> frontend.extensions().contains(dotted))
                        .map(FrontendDescriptor::id).sorted().toList();
                String reason = selected == null ? "is not registered" : "does not support the extension";
                throw new IllegalArgumentException("[NEKO-1027] Frontend selection rejected for " + dotted
                        + ": " + frontendId + " " + reason + "; available frontends: " + available);
            }
            return captureCandidate(selected);
        }
        AutomaticEntry entry = findAutomatic(dotted);
        if (entry != null) {
            return new Capture(entry.language(), entry.compiler(), revision, entry.frontend());
        }
        return new Capture(null, null, revision, NATIVE_EXTENSIONS.contains(dotted)
                ? NATIVE_FALLBACK.frontend() : null);
    }

    private AutomaticEntry findAutomatic(String dotted) {
        String bare = dotted.substring(1);
        for (int i = registrations.size() - 1; i >= 0; i--) {
            AutomaticEntry entry = registrations.get(i);
            if (entry.matchesExtension(dotted, bare)) {
                return entry;
            }
        }
        return null;
    }

    private Capture captureCandidate(Candidate candidate) {
        NekoScriptLanguage language = candidate.language();
        return new Capture(language, language.compiler(), revision, candidate.frontend());
    }

    /// Returns an immutable snapshot of the named frontend catalog.
    public synchronized List<FrontendDescriptor> frontends() {
        return frontends.values().stream().map(Candidate::frontend).toList();
    }

    /// Uses the same last-wins rule as [#getCompiler(String)] and returns the whole language entry.
    public synchronized NekoScriptLanguage getLanguage(String extension) {
        AutomaticEntry entry = findAutomatic(normalizeExtension(extension));
        return entry == null ? null : entry.language();
    }

    public synchronized Set<String> supportedExtensions() {
        return Set.copyOf(registeredExtensionsInOrder());
    }

    public synchronized List<String> supportedExtensionsInOrder() {
        return List.copyOf(registeredExtensionsInOrder());
    }

    public synchronized List<NekoScriptLanguage> languages() {
        return registrations.stream()
                .map(AutomaticEntry::language)
                .filter(Objects::nonNull)
                .toList();
    }

    public synchronized boolean isSupportedScriptExtension(String extension) {
        String normalized = normalizeExtension(extension);
        return NATIVE_EXTENSIONS.contains(normalized)
                || findAutomatic(normalized) != null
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

    public static boolean isNativeScriptExtension(String extension) {
        return NATIVE_EXTENSIONS.contains(normalizeExtension(extension));
    }

    public static String normalizeExtension(String extension) {
        if (extension == null || extension.isBlank()) {
            throw new IllegalArgumentException("Script extension must not be blank");
        }
        String normalized = extension.toLowerCase(Locale.ROOT).trim();
        return normalized.startsWith(".") ? normalized : "." + normalized;
    }

    private NekoScriptLanguage normalizedLanguage(NekoScriptLanguage language) {
        Set<String> extensions = new LinkedHashSet<>();
        for (String extension : language.extensions()) {
            extensions.add(normalizeExtension(extension));
        }
        return new NekoScriptLanguage(language.id(), extensions, language.compiler());
    }

    private List<String> registeredExtensionsInOrder() {
        LinkedHashSet<String> extensions = new LinkedHashSet<>(NATIVE_EXTENSIONS_IN_ORDER);
        extensions.addAll(extraExtensions);
        for (AutomaticEntry entry : registrations) {
            if (entry.language() == null) {
                continue;
            }
            for (String extension : entry.language().extensions()) {
                extensions.add(normalizeExtension(extension));
            }
        }
        return List.copyOf(extensions);
    }

    private void requireMutable() {
        if (frozen) {
            throw new IllegalStateException("Script compiler registry is frozen after plugin bootstrap");
        }
    }

    private record Candidate(NekoScriptLanguage language, FrontendDescriptor frontend) {}

    private record AutomaticEntry(NekoScriptLanguage language, IScriptCompiler compiler, FrontendDescriptor frontend) {
        boolean matchesExtension(String dotted, String bare) {
            return (language != null && language.extensions().contains(dotted))
                    || compiler.canCompile(dotted) || compiler.canCompile(bare);
        }

        boolean hasLanguageId(String id) {
            return language != null && language.id().equals(id);
        }
    }

    /// Stable identity and semantic capabilities independent of automatic registration order.
    public record FrontendDescriptor(String id, String languageId, Set<String> extensions,
                                     String implementationRevision, FrontendSemantics semantics) {
        public FrontendDescriptor {
            extensions = Set.copyOf(extensions);
        }
    }

    /// Atomic compiler binding and revision; the descriptor is absent for unnamed implementations.
    public record Capture(NekoScriptLanguage language, IScriptCompiler compiler,
                          long revision, FrontendDescriptor frontend) {
        public Capture(NekoScriptLanguage language, IScriptCompiler compiler, long revision) {
            this(language, compiler, revision, null);
        }
    }
}
