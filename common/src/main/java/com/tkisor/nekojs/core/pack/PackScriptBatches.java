package com.tkisor.nekojs.core.pack;

import com.tkisor.nekojs.script.ScriptContainer;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/// Discovery supplies versioned packs in dependency order. The workspace and simple
/// directories share the first context. File-level ordering applies within each context.
public final class PackScriptBatches {
    private static final String LEGACY = "";
    private final Map<String, List<ScriptContainer>> batches = new LinkedHashMap<>();

    public PackScriptBatches(List<ScriptContainer> scripts) {
        batches.put(LEGACY, new ArrayList<>());
        for (var script : scripts) {
            var pack = script.pack;
            String key = pack == null || pack.manifest().descriptor() == null ? LEGACY : pack.selector();
            batches.computeIfAbsent(key, ignored -> new ArrayList<>()).add(script);
        }
    }

    public List<ScriptContainer> legacy() { return batches.get(LEGACY); }
    public List<ScriptContainer> entries(ScriptPack pack) { return batches.getOrDefault(pack.selector(), List.of()); }
    public Collection<List<ScriptContainer>> ordered() { return batches.values(); }
}
