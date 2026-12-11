package com.tkisor.nekojs.api.stage.gate;

import com.tkisor.nekojs.api.annotation.HideFromJS;
import com.tkisor.nekojs.api.data.NekoId;
import com.tkisor.nekojs.api.stage.StageScope;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.UnaryOperator;

/// Internal validation and immutable collection helpers shared by stage gate builders, declarations,
/// and [com.tkisor.nekojs.api.stage.StableStageGatesEvent].
@HideFromJS
public final class StageGateSupport {
    private StageGateSupport() {
    }

    static NekoId requireRuleId(NekoId id) {
        if (id == null) {
            throw new IllegalArgumentException("[NEKO-4071] Stage gate id cannot be null");
        }
        return id;
    }

    static String requireStage(String stage) {
        if (stage == null || stage.isBlank()) {
            throw new IllegalArgumentException("[NEKO-4071] Stage gate stage name cannot be null or blank");
        }
        return stage.trim();
    }

    static StageScope requireScope(StageScope scope) {
        if (scope == null) {
            throw new IllegalArgumentException("[NEKO-4071] Stage gate scope cannot be null");
        }
        return scope;
    }

    @HideFromJS
    public static void addIds(Set<NekoId> target, NekoId[] ids, String label) {
        addValidated(target, ids, label, label, UnaryOperator.identity());
    }

    static void addTagIds(Set<NekoId> target, NekoId[] tags) {
        addValidated(target, tags, "tags", "tag", StageGateSupport::normalizeTagId);
    }

    static void addNamespaces(Set<String> target, String[] modIds) {
        addValidated(target, modIds, "namespaces", "namespace", StageGateSupport::validateNamespace);
    }

    static <T> void addValidated(
            Collection<T> target,
            T[] values,
            String arrayLabel,
            String entryLabel,
            UnaryOperator<T> validator) {
        if (values == null) {
            throw new IllegalArgumentException("[NEKO-4071] Stage gate " + arrayLabel + " array cannot be null");
        }
        for (T value : values) {
            if (value == null) {
                throw new IllegalArgumentException("[NEKO-4071] Stage gate " + entryLabel + " entry cannot be null");
            }
            target.add(validator.apply(value));
        }
    }

    static NekoId normalizeTagId(NekoId tag) {
        String ns = tag.namespace();
        String path = tag.path();
        boolean changed = false;
        if (ns.startsWith("#")) {
            ns = ns.substring(1);
            if (ns.isBlank() || ns.indexOf('#') >= 0) {
                throw new IllegalArgumentException(
                        "[NEKO-4071] Stage gate tag namespace cannot be blank or contain '#': " + tag);
            }
            changed = true;
        }
        if (path.startsWith("#")) {
            path = path.substring(1);
            if (path.isBlank() || path.indexOf('#') >= 0) {
                throw new IllegalArgumentException(
                        "[NEKO-4071] Stage gate tag path cannot be blank or contain '#': " + tag);
            }
            changed = true;
        }
        return changed ? NekoId.of(ns, path) : tag;
    }

    static String validateNamespace(String modId) {
        if (!NekoId.isValidNamespace(modId)) {
            throw new IllegalArgumentException(
                    "[NEKO-4071] Stage gate namespace must match [a-z0-9_.-]+, got: " + modId);
        }
        return modId;
    }

    static <T> Set<T> immutableSet(Set<T> values, String label, UnaryOperator<T> normalizer) {
        if (values == null) {
            throw new IllegalArgumentException("[NEKO-4071] Stage gate " + label + " set cannot be null");
        }
        LinkedHashSet<T> copy = new LinkedHashSet<>(values.size());
        for (T value : values) {
            if (value == null) {
                throw new IllegalArgumentException("[NEKO-4071] Stage gate " + label + " entry cannot be null");
            }
            copy.add(normalizer.apply(value));
        }
        return Collections.unmodifiableSet(copy);
    }

    static <T> List<T> immutableList(List<T> values, String listLabel, String entryLabel) {
        if (values == null) {
            throw new IllegalArgumentException("[NEKO-4071] Stage gate " + listLabel + " list cannot be null");
        }
        List<T> copy = new ArrayList<>(values.size());
        for (T value : values) {
            if (value == null) {
                throw new IllegalArgumentException("[NEKO-4071] Stage gate " + entryLabel + " entry cannot be null");
            }
            copy.add(value);
        }
        return Collections.unmodifiableList(copy);
    }

    static void requireTarget(NekoId id, boolean hasTarget) {
        if (!hasTarget) {
            throw new IllegalArgumentException(
                    "[NEKO-4071] Stage gate '" + id + "' must declare at least one target");
        }
    }
}
