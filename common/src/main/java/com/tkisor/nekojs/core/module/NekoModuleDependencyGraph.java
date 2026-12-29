package com.tkisor.nekojs.core.module;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public final class NekoModuleDependencyGraph {
    private final Set<String> entryModules = ConcurrentHashMap.newKeySet();
    private final Map<String, Set<String>> dependenciesByParent = new ConcurrentHashMap<>();
    private final Map<String, Set<String>> parentsByDependency = new ConcurrentHashMap<>();

    public void clear() {
        entryModules.clear();
        dependenciesByParent.clear();
        parentsByDependency.clear();
    }

    public void markEntry(String moduleId) {
        if (moduleId == null || moduleId.isBlank()) return;
        entryModules.add(moduleId);
    }

    public void recordDependency(String parentId, String childId) {
        if (parentId == null || parentId.isBlank() || childId == null || childId.isBlank()) return;
        dependenciesByParent.computeIfAbsent(parentId, ignored -> ConcurrentHashMap.newKeySet()).add(childId);
        parentsByDependency.computeIfAbsent(childId, ignored -> ConcurrentHashMap.newKeySet()).add(parentId);
    }

    /// Package manifests and project paths affect the requesting module only. The
    /// same target may also be reached directly without consulting these files.
    void recordResolution(String parent, NekoResolvedModule child) {
        if (child == null || child.special()) return;
        recordDependency(parent, child.id());
        for (String input : child.resolutionInputs()) recordDependency(parent, input);
    }

    public void clearDependencies(String parentId) {
        detachDependencies(parentId);
    }

    /// Returns just the previous direct dependencies so a failed execution can retry them.
    Set<String> detachDependencies(String parentId) {
        if (parentId == null || parentId.isBlank()) return Set.of();
        Set<String> children = dependenciesByParent.remove(parentId);
        if (children == null) return Set.of();
        for (String child : children) {
            Set<String> parents = parentsByDependency.get(child);
            if (parents != null) {
                parents.remove(parentId);
                if (parents.isEmpty()) {
                    parentsByDependency.remove(child);
                }
            }
        }
        return children;
    }

    public List<String> affectedEntries(String moduleId) {
        return affectedModules(moduleId).stream().filter(entryModules::contains).toList();
    }

    public List<String> affectedModules(String moduleId) {
        return collect(moduleId, parentsByDependency);
    }

    public List<String> dependencyModules(String moduleId) {
        return collect(moduleId, dependenciesByParent);
    }

    public void removeModule(String moduleId) {
        if (moduleId == null || moduleId.isBlank()) return;
        entryModules.remove(moduleId);
        clearDependencies(moduleId);
        Set<String> parents = parentsByDependency.remove(moduleId);
        if (parents == null) return;
        for (String parent : parents) {
            Set<String> children = dependenciesByParent.get(parent);
            if (children != null) {
                children.remove(moduleId);
                if (children.isEmpty()) {
                    dependenciesByParent.remove(parent);
                }
            }
        }
    }

    private List<String> collect(String moduleId, Map<String, Set<String>> graph) {
        if (moduleId == null || moduleId.isBlank()) return List.of();
        Set<String> modules = new LinkedHashSet<>();
        ArrayDeque<String> queue = new ArrayDeque<>();
        queue.add(moduleId);
        while (!queue.isEmpty()) {
            String current = queue.removeFirst();
            if (!modules.add(current)) {
                continue;
            }
            Set<String> next = graph.getOrDefault(current, Collections.emptySet());
            queue.addAll(next);
        }
        return new ArrayList<>(modules);
    }
}
