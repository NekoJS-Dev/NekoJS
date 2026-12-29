package com.tkisor.nekojs.core.module;

import java.util.Set;

/// Both package exports and project path maps choose one pattern before trying targets.
/// An exact key wins. A single wildcard captures the part between two literal fragments.
record ModulePattern(String key, String capture) {
    static ModulePattern match(Set<String> keys, String request, boolean preferLongerSuffix) {
        if (keys.contains(request)) return new ModulePattern(request, null);
        ModulePattern best = null;
        int prefix = -1;
        for (var key : keys) {
            int star = key.indexOf('*');
            if (star < 0 || star != key.lastIndexOf('*') || star < prefix) continue;
            if (star == prefix && (!preferLongerSuffix || key.length() <= best.key.length())) continue;
            int end = request.length() - (key.length() - star - 1);
            if (end < star || !request.startsWith(key.substring(0, star)) || !request.endsWith(key.substring(star + 1))) {
                continue;
            }
            prefix = star;
            best = new ModulePattern(key, request.substring(star, end));
        }
        return best;
    }

    String substitute(String target) {
        return capture == null ? target : target.replace("*", capture);
    }
}
