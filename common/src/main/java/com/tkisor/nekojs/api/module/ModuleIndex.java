package com.tkisor.nekojs.api.module;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/// Read-only lookup for frontends and declaration backends. Analysis and standalone compilation
/// use the empty index. Aliases share a surface, and re-exports retain the defining module's
/// type scope. The index retains no compiler or guest values.
public final class ModuleIndex {
    private static final ModuleIndex EMPTY = new ModuleIndex(Map.of());
    private final Map<String, ModuleSurface> modules;

    private ModuleIndex(Map<String, ModuleSurface> modules) {
        this.modules = Map.copyOf(modules);
    }

    public static ModuleIndex empty() {
        return EMPTY;
    }

    public static ModuleIndex of(List<ModuleContract> contracts) {
        if (contracts.isEmpty()) return empty();
        var sources = new HashMap<String, ModuleContract>();
        for (var contract : contracts) {
            for (String id : contract.specifiers()) {
                if (sources.putIfAbsent(id, contract) != null) {
                    throw new IllegalArgumentException("Duplicate module specifier in index: " + id);
                }
            }
        }
        return new ModuleIndex(ModuleSurface.link(contracts, sources));
    }

    /// Looks up the canonical contract, including local type definitions, through any alias.
    public Optional<ModuleContract> resolve(String specifier) {
        return Optional.ofNullable(modules.get(specifier)).map(ModuleSurface::contract);
    }

    /// Concrete re-exports after resolving wildcards, conflicts and local overrides.
    public List<ModuleApi.Reexport> reexports(String specifier) {
        var surface = modules.get(specifier);
        return surface == null ? List.of() : surface.reexports();
    }

    public Optional<ModuleType> find(String specifier, String exportName) {
        return Optional.ofNullable(symbol(specifier, exportName)).map(ModuleSurface.Symbol::value);
    }

    private ModuleSurface.Symbol symbol(String specifier, String exportName) {
        var surface = modules.get(specifier);
        return surface == null ? null : surface.exports().get(exportName);
    }

    /// Only automatically construct values known to require construction. A factory callable
    /// with or without `new` can have different behavior in those two cases.
    public boolean isConstructor(String specifier, String exportName) {
        var symbol = symbol(specifier, exportName);
        if (symbol == null) return false;
        ModuleType type = symbol.value();
        if (type instanceof ModuleType.Refined refined) type = refined.original();
        if (type instanceof ModuleType.Named) {
            var types = modules.get(symbol.owner()).definitions();
            var visited = new HashSet<String>();
            while (type instanceof ModuleType.Named reference && visited.add(reference.name())) {
                type = types.get(reference.name());
            }
        }
        return type instanceof ModuleType.Constructor
                || type instanceof ModuleType.Shape shape && shape.calls().isEmpty() && !shape.constructors().isEmpty();
    }
}
