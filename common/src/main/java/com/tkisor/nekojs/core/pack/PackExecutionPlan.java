package com.tkisor.nekojs.core.pack;

import com.tkisor.nekojs.api.ScriptType;

import java.util.List;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** File execution order and exclusions from current source content; no scripts are evaluated. */
public record PackExecutionPlan(ScriptType type, List<PackScriptView> entries, String orderWarning,
                                Map<String, String> blockedPacks) {
    public PackExecutionPlan {
        entries = List.copyOf(entries);
        blockedPacks = Collections.unmodifiableMap(new LinkedHashMap<>(blockedPacks));
    }
}
