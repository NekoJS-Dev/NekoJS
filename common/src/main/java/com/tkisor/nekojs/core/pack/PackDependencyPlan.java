package com.tkisor.nekojs.core.pack;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.platform.Platform;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Presence/version conditions and deterministic package ordering, separate from live capabilities. */
public record PackDependencyPlan(List<ScriptPack> ordered, Map<String, String> blocked,
                                 Map<String, List<String>> dependencies) {
    public PackDependencyPlan {
        ordered = List.copyOf(ordered);
        blocked = Collections.unmodifiableMap(new LinkedHashMap<>(blocked));
        Map<String, List<String>> copied = new LinkedHashMap<>();
        dependencies.forEach((key, values) -> copied.put(key, List.copyOf(values)));
        dependencies = Collections.unmodifiableMap(copied);
    }

    public record Environment(String loader, String minecraft, Map<String, String> mods) {
        public Environment { mods = Map.copyOf(mods); }
        public static Environment current() {
            Map<String, String> mods = new LinkedHashMap<>();
            Platform.getMods().forEach((id, mod) -> mods.put(id, mod.getVersion()));
            return new Environment(Platform.getLoaderId(), Platform.getMcVersion(), mods);
        }
    }

    public static PackDependencyPlan resolve(List<ScriptPack> packs, Environment environment) {
        return resolve(packs, environment, null);
    }

    /// Resolve only the capabilities visible to this script type. A package-wide plan uses shared declarations.
    public static PackDependencyPlan resolve(List<ScriptPack> packs, Environment environment, ScriptType type) {
        return plan(packs, Objects.requireNonNull(environment), type);
    }

    /// The receiving client checks loader and mod conditions against its own environment.
    public static PackDependencyPlan forDistribution(List<ScriptPack> packs) {
        return plan(packs, null, ScriptType.CLIENT);
    }

    private static PackDependencyPlan plan(List<ScriptPack> packs, Environment environment, ScriptType type) {
        Map<String, ScriptPack> bySelector = new LinkedHashMap<>();
        Map<String, String> blocked = new LinkedHashMap<>();
        Map<String, List<String>> edges = new LinkedHashMap<>();
        for (ScriptPack pack : packs) {
            if (bySelector.putIfAbsent(pack.selector(), pack) != null) {
                blocked.put(pack.selector(), "duplicate source identity");
            }
            if (!pack.enabled()) blocked.putIfAbsent(pack.selector(), "configured disabled");
            edges.putIfAbsent(pack.selector(), new ArrayList<>());
        }
        for (ScriptPack pack : packs) {
            PackDescriptor descriptor = pack.manifest().descriptor();
            if (descriptor == null) continue;
            String selector = pack.selector();
            String mismatch = environment == null ? null : environmentMismatch(descriptor, environment);
            if (mismatch != null) blocked.putIfAbsent(selector, mismatch);
            Map<String, String> prerequisites = new LinkedHashMap<>(descriptor.dependencies());
            descriptor.capabilities(type).requires().keySet().forEach(provider -> prerequisites.putIfAbsent(provider, "*"));
            for (var dependency : prerequisites.entrySet()) {
                ScriptPack provider = resolveProvider(pack, dependency.getKey(), bySelector);
                if (provider == null) {
                    blocked.putIfAbsent(selector, "dependency " + dependency.getKey() + " is missing in its allowed source");
                } else {
                    edges.get(selector).add(provider.selector());
                    if (!PackVersion.satisfies(provider.version(), dependency.getValue())) {
                        blocked.putIfAbsent(selector, "dependency " + provider.selector() + " version " + provider.version()
                                + " does not satisfy " + dependency.getValue());
                    }
                }
            }
        }
        propagateBlocked(edges, blocked);
        Set<String> remaining = new LinkedHashSet<>(bySelector.keySet());
        remaining.removeAll(blocked.keySet());
        List<ScriptPack> ordered = new ArrayList<>();
        while (!remaining.isEmpty()) {
            List<String> ready = remaining.stream().filter(selector -> edges.get(selector).stream()
                    .noneMatch(remaining::contains)).toList();
            if (ready.isEmpty()) {
                for (String selector : remaining) blocked.put(selector, "dependency cycle or dependency on a cycle: "
                        + String.join(", ", edges.get(selector)));
                break;
            }
            for (String selector : ready) ordered.add(bySelector.get(selector));
            remaining.removeAll(ready);
        }
        return new PackDependencyPlan(ordered, blocked, edges);
    }

    private static void propagateBlocked(Map<String, List<String>> edges, Map<String, String> blocked) {
        boolean changed;
        do {
            changed = false;
            for (var entry : edges.entrySet()) {
                if (blocked.containsKey(entry.getKey())) continue;
                for (String provider : entry.getValue()) {
                    if (blocked.containsKey(provider)) {
                        blocked.put(entry.getKey(), "dependency " + provider + " is blocked: " + blocked.get(provider));
                        changed = true;
                        break;
                    }
                }
            }
        } while (changed);
    }

    private static ScriptPack resolveProvider(ScriptPack consumer, String dependency, Map<String, ScriptPack> packs) {
        boolean cached = consumer.scope() == ScriptPackScope.SERVER_CACHE;
        ScriptPackScope origin = consumer.origin();
        if (dependency.startsWith("SERVER_CACHE:")) {
            if (!cached) return null;
            ScriptPack match = packs.get(dependency);
            if (match == null || (origin != ScriptPackScope.WORLD && match.origin() == ScriptPackScope.WORLD)) return null;
            return match;
        }
        int colon = dependency.indexOf(':');
        if (colon >= 0) {
            String prefix = dependency.substring(0, colon);
            String id = dependency.substring(colon + 1);
            if (prefix.equals("WORLD") && origin != ScriptPackScope.WORLD) return null;
            return switch (prefix) {
                case "GLOBAL" -> find(packs, cached, ScriptPackScope.GLOBAL, id);
                case "WORLD" -> find(packs, cached, ScriptPackScope.WORLD, id);
                case "MOD" -> cached ? null : packs.get(dependency);
                default -> null;
            };
        }
        ScriptPack sameSource = find(packs, cached, origin, dependency);
        if (sameSource != null) return sameSource;
        if (origin != ScriptPackScope.GLOBAL) {
            ScriptPack global = find(packs, cached, ScriptPackScope.GLOBAL, dependency);
            if (global != null) return global;
        }
        return cached || origin == ScriptPackScope.MOD ? null : packs.get("MOD:" + dependency);
    }

    private static ScriptPack find(Map<String, ScriptPack> packs, boolean cached, ScriptPackScope origin, String id) {
        if (!cached) return packs.get(origin.name() + ":" + id);
        if (origin == ScriptPackScope.SERVER_CACHE) return packs.get("SERVER_CACHE:" + id);
        return packs.get("SERVER_CACHE:" + origin.idSegment() + ":" + id);
    }

    public static ScriptPack providerFor(ScriptPack consumer, String dependency, List<ScriptPack> packs) {
        Map<String, ScriptPack> sources = new LinkedHashMap<>();
        packs.forEach(pack -> sources.putIfAbsent(pack.selector(), pack));
        return resolveProvider(consumer, dependency, sources);
    }

    private static String environmentMismatch(PackDescriptor descriptor, Environment environment) {
        if (!descriptor.loaders().isEmpty() && !descriptor.loaders().contains(environment.loader())) {
            return "loader " + environment.loader() + " is not allowed";
        }
        if (!PackVersion.satisfies(environment.minecraft(), descriptor.minecraft())) {
            return "Minecraft " + environment.minecraft() + " does not satisfy " + descriptor.minecraft();
        }
        for (var mod : descriptor.mods().entrySet()) {
            String version = environment.mods().get(mod.getKey());
            if (version == null) return "mod " + mod.getKey() + " is missing";
            try {
                if (!PackVersion.satisfiesMod(version, mod.getValue())) {
                    return "mod " + mod.getKey() + " " + version + " does not satisfy " + mod.getValue();
                }
            } catch (IllegalArgumentException invalid) {
                return "mod " + mod.getKey() + " has unsupported version " + version + " for " + mod.getValue();
            }
        }
        return null;
    }
}
