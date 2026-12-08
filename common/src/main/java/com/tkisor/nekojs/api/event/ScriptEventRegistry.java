package com.tkisor.nekojs.api.event;

import com.tkisor.nekojs.api.plugin.IPluginRuntime;
import com.tkisor.nekojs.api.ScriptType;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import graal.graalvm.polyglot.Context;
import java.util.function.Predicate;

public final class ScriptEventRegistry {
    private static final Map<String, ScriptEventDefinition> DEFINITIONS = new LinkedHashMap<>();

    private ScriptEventRegistry() {}

    public static synchronized void validateAvailable(IPluginRuntime runtime, ScriptType targetType, String groupName, String eventName) {
        Objects.requireNonNull(runtime, "runtime");
        if (runtime.eventGroups().values().stream().anyMatch(group -> group.name().equals(groupName))) {
            throw new IllegalArgumentException("Script event group conflicts with built-in event group: " + groupName);
        }
        for (ScriptType type : ScriptType.all()) {
            if (runtime.bindings(type).containsKey(groupName)) {
                throw new IllegalArgumentException("Script event group conflicts with built-in binding: " + groupName);
            }
        }
        if (DEFINITIONS.containsKey(key(targetType, groupName, eventName))) {
            throw new IllegalArgumentException("Script event already registered: " + groupName + "." + eventName + " for " + targetType);
        }
    }

    /**
     * Register a custom script event definition.
     *
     * <p>Same-source re-registration is a replacement, not an error: after a per-file STARTUP
     * reload, {@code ScriptEvents.post} re-fires every startup listener, so the same script may
     * register the same group/event with the same {@code sourceScriptId} again. The old definition
     * is unregistered and replaced. A different {@code sourceScriptId} for the same key is still a
     * hard duplicate.
     */
    public static synchronized void register(IPluginRuntime runtime, ScriptEventDefinition definition) {
        Objects.requireNonNull(definition, "definition");
        String registrationKey = key(definition.targetType(), definition.groupName(), definition.eventName());
        ScriptEventDefinition existing = DEFINITIONS.get(registrationKey);
        if (existing != null) {
            if (!Objects.equals(existing.sourceScriptId(), definition.sourceScriptId())) {
                throw new IllegalArgumentException("Script event already registered: " + definition.groupName() + "." + definition.eventName() + " for " + definition.targetType());
            }
            existing.unregister();
        } else {
            validateAvailable(runtime, definition.targetType(), definition.groupName(), definition.eventName());
        }
        DEFINITIONS.put(registrationKey, definition);
    }

    public static synchronized Map<String, Map<String, ScriptEventDefinition>> groupsFor(ScriptType type) {
        Map<String, Map<String, ScriptEventDefinition>> groups = new LinkedHashMap<>();
        for (ScriptEventDefinition definition : DEFINITIONS.values()) {
            if (!definition.canApplyOn(type)) {
                continue;
            }
            groups.computeIfAbsent(definition.groupName(), ignored -> new LinkedHashMap<>())
                    .put(definition.eventName(), definition);
        }
        return groups;
    }

    /** All current dynamic script event definitions, as a copied snapshot for read-only catalog and probe consumers. */
    public static synchronized List<ScriptEventDefinition> definitions() {
        return List.copyOf(DEFINITIONS.values());
    }

    public static synchronized void clearListeners(ScriptType type) {
        for (ScriptEventDefinition definition : DEFINITIONS.values()) {
            if (definition.canApplyOn(type)) {
                definition.clearListeners(type);
            }
        }
    }

    public static synchronized void clearListeners(ScriptType type, String scriptId) {
        if (scriptId == null || scriptId.isBlank()) {
            return;
        }
        for (ScriptEventDefinition definition : DEFINITIONS.values()) {
            if (definition.canApplyOn(type)) {
                definition.clearListeners(type, scriptId);
            }
        }
    }

    /**
     * Removes the dynamic event listeners whose script id starts with {@code scriptIdPrefix}.
     * Used when a whole script pack is unloaded.
     */
    public static synchronized void clearListenersByPrefix(ScriptType type, String scriptIdPrefix) {
        if (scriptIdPrefix == null || scriptIdPrefix.isBlank()) {
            return;
        }
        for (ScriptEventDefinition definition : DEFINITIONS.values()) {
            if (definition.canApplyOn(type)) {
                definition.clearListenersByPrefix(type, scriptIdPrefix);
            }
        }
    }

    /** Commit candidate listeners on custom event buses without clearing them first. */
    public static synchronized void commitPendingListeners(
            ScriptType type, List<EventBusJS.PendingListener> pending) {
        for (ScriptEventDefinition definition : DEFINITIONS.values()) {
            if (definition.canApplyOn(type)) {
                definition.bus().commitPendingListeners(type, pending);
            }
        }
    }

    /** Prepare custom event buses for the bridge-wide pending listener transaction. */
    public static synchronized List<EventBusJS.PendingCommit> preparePendingListeners(
            ScriptType type, List<EventBusJS.PendingListener> pending) {
        return preparePendingListeners(type, pending, context -> true);
    }

    public static synchronized List<EventBusJS.PendingCommit> preparePendingListeners(
            ScriptType type, List<EventBusJS.PendingListener> pending,
            Predicate<Context> replaced) {
        List<EventBusJS.PendingCommit> commits = new ArrayList<>();
        try {
            for (ScriptEventDefinition definition : DEFINITIONS.values()) {
                if (definition.canApplyOn(type)) {
                    commits.add(definition.bus().preparePendingListeners(type, pending, replaced));
                }
            }
            return commits;
        } catch (Throwable failure) {
            for (int index = commits.size() - 1; index >= 0; index--) {
                commits.get(index).rollback();
            }
            if (failure instanceof RuntimeException runtimeFailure) throw runtimeFailure;
            if (failure instanceof Error errorFailure) throw errorFailure;
            throw new IllegalStateException("Failed to prepare script event listener batch", failure);
        }
    }

    public static synchronized void clearDefinitions(ScriptType targetType) {
        List<String> keys = new ArrayList<>();
        List<ScriptEventDefinition> definitions = new ArrayList<>();
        for (Map.Entry<String, ScriptEventDefinition> entry : DEFINITIONS.entrySet()) {
            if (entry.getValue().targetType() == targetType) {
                keys.add(entry.getKey());
                definitions.add(entry.getValue());
            }
        }
        keys.forEach(DEFINITIONS::remove);
        definitions.forEach(ScriptEventDefinition::unregister);
    }

    public static synchronized void clearDefinitions(ScriptType targetType, String sourceScriptId) {
        if (sourceScriptId == null || sourceScriptId.isBlank()) {
            return;
        }
        List<String> keys = new ArrayList<>();
        List<ScriptEventDefinition> definitions = new ArrayList<>();
        for (Map.Entry<String, ScriptEventDefinition> entry : DEFINITIONS.entrySet()) {
            if (entry.getValue().targetType() == targetType && sourceScriptId.equals(entry.getValue().sourceScriptId())) {
                keys.add(entry.getKey());
                definitions.add(entry.getValue());
            }
        }
        keys.forEach(DEFINITIONS::remove);
        definitions.forEach(ScriptEventDefinition::unregister);
    }

    /**
     * Removes the dynamic event definitions whose sourceScriptId starts with
     * {@code sourceScriptIdPrefix}. Used when a whole script pack is unloaded.
     */
    public static synchronized void clearDefinitionsByPrefix(ScriptType targetType, String sourceScriptIdPrefix) {
        if (sourceScriptIdPrefix == null || sourceScriptIdPrefix.isBlank()) {
            return;
        }
        List<String> keys = new ArrayList<>();
        List<ScriptEventDefinition> definitions = new ArrayList<>();
        for (Map.Entry<String, ScriptEventDefinition> entry : DEFINITIONS.entrySet()) {
            String source = entry.getValue().sourceScriptId();
            if (entry.getValue().targetType() == targetType && source != null && source.startsWith(sourceScriptIdPrefix)) {
                keys.add(entry.getKey());
                definitions.add(entry.getValue());
            }
        }
        keys.forEach(DEFINITIONS::remove);
        definitions.forEach(ScriptEventDefinition::unregister);
    }

    private static String key(ScriptType targetType, String groupName, String eventName) {
        return targetType.name() + ":" + groupName + "." + eventName;
    }
}
