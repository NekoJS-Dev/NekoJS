package com.tkisor.nekojs.api.stage.gate;

import com.tkisor.nekojs.api.annotation.Doc;
import com.tkisor.nekojs.api.annotation.HideFromJS;
import com.tkisor.nekojs.api.data.NekoId;
import com.tkisor.nekojs.api.stage.StageScope;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * Discriminator for declarative stage gate categories supported by {@code StageEvents.gates}.
 */
@Doc("Discriminator for declarative stage gate categories supported by StageEvents.gates.")
public enum StageGateKind {
    ITEM,
    BLOCK,
    RECIPE,
    CONTAINER,
    DIMENSION,
    REGION,
    ENTITY,
    EFFECT,
    ENCHANT,
    LOOT;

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
        if (ids == null) {
            throw new IllegalArgumentException("[NEKO-4071] Stage gate " + label + " array cannot be null");
        }
        for (NekoId item : ids) {
            if (item == null) {
                throw new IllegalArgumentException("[NEKO-4071] Stage gate " + label + " entry cannot be null");
            }
            target.add(item);
        }
    }

    static void addTagIds(Set<NekoId> target, NekoId[] tags) {
        if (tags == null) {
            throw new IllegalArgumentException("[NEKO-4071] Stage gate tags array cannot be null");
        }
        for (NekoId tag : tags) {
            if (tag == null) {
                throw new IllegalArgumentException("[NEKO-4071] Stage gate tag entry cannot be null");
            }
            target.add(normalizeTagId(tag));
        }
    }

    static NekoId normalizeTagId(NekoId tag) {
        if (tag.namespace().startsWith("#")) {
            String ns = tag.namespace().substring(1);
            if (ns.isBlank()) {
                throw new IllegalArgumentException("[NEKO-4071] Stage gate tag namespace cannot be blank: " + tag);
            }
            return NekoId.of(ns, tag.path());
        }
        if (NekoId.DEFAULT_NAMESPACE.equals(tag.namespace()) && tag.path().startsWith("#")) {
            String path = tag.path().substring(1);
            if (path.isBlank()) {
                throw new IllegalArgumentException("[NEKO-4071] Stage gate tag path cannot be blank: " + tag);
            }
            return NekoId.of(tag.namespace(), path);
        }
        return tag;
    }

    static void addNamespaces(Set<String> target, String[] modIds) {
        if (modIds == null) {
            throw new IllegalArgumentException("[NEKO-4071] Stage gate namespaces array cannot be null");
        }
        for (String modId : modIds) {
            validateNamespace(modId);
            target.add(modId);
        }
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

    static void requireTarget(NekoId id, boolean hasTarget) {
        if (!hasTarget) {
            throw new IllegalArgumentException(
                    "[NEKO-4071] Stage gate '" + id + "' must declare at least one target");
        }
    }
}
