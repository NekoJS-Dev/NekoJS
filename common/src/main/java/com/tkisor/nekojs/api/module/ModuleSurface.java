package com.tkisor.nekojs.api.module;

import com.tkisor.nekojs.api.module.ModuleApi.Reexport;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/// Links an already-described graph once, regardless of registration order. Only public names
/// cross module boundaries. In particular, a re-export never copies a declaration into a scope
/// where its local type names could resolve differently.
record ModuleSurface(ModuleContract contract, Map<String, Symbol> exports,
                     Map<String, ModuleType> definitions, List<Reexport> reexports) {
    record Symbol(String owner, String name, ModuleType value, boolean definesType) {
        Symbol asType() {
            return new Symbol(owner, name, null, true);
        }
    }

    static Map<String, ModuleSurface> link(List<ModuleContract> modules, Map<String, ModuleContract> sources) {
        var linked = new HashMap<String, ModuleSurface>();
        var path = new LinkedHashSet<String>();
        for (var module : modules) link(module, sources, linked, path);
        return linked;
    }

    private static ModuleSurface link(ModuleContract module, Map<String, ModuleContract> sources,
                                      Map<String, ModuleSurface> linked, Set<String> path) {
        String id = module.id();
        if (linked.containsKey(id)) return linked.get(id);
        if (!path.add(id)) {
            throw new IllegalArgumentException("Cyclic module re-export: " + String.join(" -> ", path) + " -> " + id);
        }
        var result = project(module, specifier -> {
            var target = sources.get(specifier);
            if (target == null) {
                throw new IllegalArgumentException("Module " + id + " re-exports an unknown module " + specifier);
            }
            return link(target, sources, linked, path);
        });
        for (String specifier : module.specifiers()) linked.put(specifier, result);
        path.remove(id);
        return result;
    }

    private static ModuleSurface project(ModuleContract module, Function<String, ModuleSurface> resolve) {
        String id = module.id();
        var definitions = new LinkedHashMap<String, ModuleType>();
        var exports = new LinkedHashMap<String, Symbol>();
        for (var type : module.api().types()) {
            definitions.put(type.name(), type.type());
            exports.put(type.name(), new Symbol(id, type.name(), null, true));
        }
        for (var value : module.api().values()) {
            exports.put(value.name(), new Symbol(id, value.name(), value.type(), definitions.containsKey(value.name())));
        }

        var transfers = new LinkedHashMap<String, Reexport>();
        if (!module.api().reexports().isEmpty()) {
            forward(module.api().reexports(), resolve, exports, transfers);
        }
        if (module.format() == ScriptModule.Format.COMMON_JS && !exports.containsKey("default")) {
            exports.put("default", new Symbol(id, "default", namespace(exports), false));
        }
        return new ModuleSurface(module, Collections.unmodifiableMap(exports),
                Map.copyOf(definitions), List.copyOf(transfers.values()));
    }

    private static void forward(List<Reexport> links, Function<String, ModuleSurface> resolve,
                                Map<String, Symbol> exports, Map<String, Reexport> transfers) {
        // Local and explicit names take precedence, even when a wildcard is declared first.
        var excluded = new HashSet<>(exports.keySet());
        excluded.add("default");
        for (Reexport link : links) excluded.add(link.exported());
        for (Reexport link : links) {
            var input = resolve.apply(link.specifier());
            if (link.exported().equals("*")) {
                input.exports.forEach((name, symbol) -> {
                    if (excluded.contains(name) || link.typeOnly() && !symbol.definesType()) return;
                    var existing = exports.get(name);
                    if (existing != null) {
                        if (existing.owner().equals(symbol.owner()) && existing.name().equals(symbol.name())) {
                            if (existing.value() != null || link.typeOnly()) return;
                        } else {
                            // Different wildcard origins make this name ambiguous.
                            excluded.add(name);
                            exports.remove(name);
                            transfers.remove(name);
                            return;
                        }
                    }
                    publish(input, name, name, symbol, link.typeOnly(), exports, transfers);
                });
            } else if (!exports.containsKey(link.exported()) || transfers.containsKey(link.exported())) {
                Symbol symbol = input.export(link.imported());
                publish(input, link.imported(), link.exported(), symbol, link.typeOnly(), exports, transfers);
            }
        }
    }

    private Symbol export(String name) {
        if (name.equals("*")) return new Symbol(contract.id(), name, namespace(exports), false);
        var symbol = exports.get(name);
        // A dynamic provider can expose more than static analysis can see.
        return symbol == null ? new Symbol(contract.id(), name, ModuleType.Primitive.UNKNOWN, false) : symbol;
    }

    private static void publish(ModuleSurface input, String from, String to, Symbol symbol, boolean typeOnly,
                                Map<String, Symbol> exports, Map<String, Reexport> transfers) {
        boolean erased = typeOnly || symbol.value() == null;
        transfers.put(to, new Reexport(input.contract.id(), from, to, erased));
        exports.put(to, erased ? symbol.asType() : symbol);
    }

    private static ModuleType.Shape namespace(Map<String, Symbol> exports) {
        return new ModuleType.Shape(exports.entrySet().stream()
                .filter(entry -> entry.getValue().value() != null)
                .map(entry -> new ModuleType.Member(entry.getKey(), entry.getValue().value(), false, true, false))
                .toList());
    }
}
