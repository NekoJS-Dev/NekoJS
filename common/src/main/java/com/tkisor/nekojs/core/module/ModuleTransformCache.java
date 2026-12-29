package com.tkisor.nekojs.core.module;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.function.Predicate;

/// Root-owned, bounded cache for frontends declaring reusable transformations.
/// Each owner fixes the ESM, JSX and type checking settings for its entire lifetime.
/// The budget includes the authored source, generated code, maps and local diagnostics.
final class ModuleTransformCache {
    private final LinkedHashMap<Path, Entry> entries = new LinkedHashMap<>(16, 0.75f, true);
    private final int maxEntries;
    private final long maxCharacters;
    private long characters;
    private long epoch;
    private boolean closed;

    ModuleTransformCache() {
        this(256, 8L * 1024 * 1024);
    }

    ModuleTransformCache(int maxEntries, long maxCharacters) {
        this.maxEntries = maxEntries;
        this.maxCharacters = maxCharacters;
    }

    NekoPreparedModule prepare(Path file, String source, NekoModulePipeline.LanguageBinding binding,
                               Preparation preparation) throws Exception {
        if (!binding.capture().reusable()) {
            return preparation.prepare();
        }
        long observedEpoch;
        synchronized (this) {
            Entry entry = entries.get(file);
            if (!closed && entry != null && entry.source().equals(source) && entry.binding().equals(binding)) {
                return entry.prepared();
            }
            observedEpoch = epoch;
        }
        // Compilation does not hold the cache monitor; duplicate pure work is safe across sessions.
        NekoPreparedModule prepared = preparation.prepare();
        long weight = (long) source.length() + prepared.code().length()
                + (prepared.sourceMap() == null ? 0 : prepared.sourceMap().length());
        for (var finding : prepared.compilerFindings()) {
            weight += (long) finding.code().length() + finding.kind().length() + finding.message().length();
        }
        synchronized (this) {
            // Clear/invalidate/close cannot be undone by an already-running compilation.
            if (closed || epoch != observedEpoch || weight > maxCharacters) return prepared;
            Entry old = entries.remove(file);
            if (old != null) characters -= old.characters();
            entries.put(file, new Entry(source, binding, prepared, weight));
            characters += weight;
            var oldest = entries.entrySet().iterator();
            while (entries.size() > maxEntries || characters > maxCharacters) {
                characters -= oldest.next().getValue().characters();
                oldest.remove();
            }
        }
        return prepared;
    }

    synchronized void invalidate(Predicate<Path> matches) {
        epoch++;
        var iterator = entries.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            if (matches.test(entry.getKey())) {
                characters -= entry.getValue().characters();
                iterator.remove();
            }
        }
    }

    synchronized void clear() {
        epoch++;
        entries.clear();
        characters = 0;
    }

    synchronized void close() {
        closed = true;
        clear();
    }

    @FunctionalInterface
    interface Preparation {
        NekoPreparedModule prepare() throws Exception;
    }

    private record Entry(String source, NekoModulePipeline.LanguageBinding binding,
                         NekoPreparedModule prepared, long characters) {}
}
