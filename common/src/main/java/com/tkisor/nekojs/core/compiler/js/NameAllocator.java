package com.tkisor.nekojs.core.compiler.js;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/// Per-file generated names must avoid free references as well as declared names.
public final class NameAllocator {
    private final Map<String, Integer> next = new HashMap<>();
    private final Set<String> used = new HashSet<>();

    public void reserve(String name) { used.add(name); }

    public String allocate(String base) {
        if (used.add(base)) return base;
        int suffix = next.getOrDefault(base, 1);
        String candidate;
        do { candidate = base + "$" + suffix++; } while (!used.add(candidate));
        next.put(base, suffix);
        return candidate;
    }
}
