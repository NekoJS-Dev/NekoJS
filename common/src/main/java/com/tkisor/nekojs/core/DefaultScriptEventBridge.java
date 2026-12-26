package com.tkisor.nekojs.core;

import com.tkisor.nekojs.api.event.ScriptEventGroupJS;
import com.tkisor.nekojs.api.event.ScriptEventRegistrar;
import com.tkisor.nekojs.api.event.ScriptEventRegistry;
import com.tkisor.nekojs.api.plugin.IPluginRuntime;
import com.tkisor.nekojs.api.plugin.BootstrapRollback;
import com.tkisor.nekojs.api.ScriptType;
import graal.graalvm.polyglot.Value;
import com.tkisor.nekojs.api.event.EventBusJS;
import com.tkisor.nekojs.api.event.EventGroup;
import graal.graalvm.polyglot.Context;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

public class DefaultScriptEventBridge implements ScriptEventBridge {
    private final ScriptEventRegistrar scriptEventRegistrar;
    private volatile IPluginRuntime pluginRuntime;

    public DefaultScriptEventBridge(ScriptEventRegistrar scriptEventRegistrar) {
        this.scriptEventRegistrar = scriptEventRegistrar;
    }

    public void setPluginRuntime(IPluginRuntime pluginRuntime) {
        var previous = this.pluginRuntime;
        BootstrapRollback.onFailure(() -> { if (this.pluginRuntime == pluginRuntime) this.pluginRuntime = previous; });
        this.pluginRuntime = pluginRuntime;
    }

    private IPluginRuntime pluginRuntime() {
        IPluginRuntime rt = pluginRuntime;
        if (rt == null) {
            throw new IllegalStateException("PluginRuntime not yet initialized on DefaultScriptEventBridge");
        }
        return rt;
    }

    private List<EventGroup> lifecycleEventGroups() {
        var runtime = pluginRuntime();
        var groups = runtime.lifecycleEventGroups();
        // Older runtime adapters may not dispatch newly added default methods.
        return groups.isEmpty() ? List.copyOf(runtime.eventGroups().values()) : groups;
    }

    private List<EventBusJS<?, ?>> lifecycleBuses(ScriptType type) {
        var seen = Collections.newSetFromMap(
                new IdentityHashMap<EventBusJS<?, ?>, Boolean>());
        var result = new ArrayList<EventBusJS<?, ?>>();
        for (var group : lifecycleEventGroups()) {
            for (var holder : group.viewBuses().values()) {
                if (holder.canApplyOn(type) && seen.add(holder.getBus(type))) result.add(holder.getBus(type));
            }
        }
        return result;
    }

    @Override
    public void bindEvents(Value bindings, ScriptType type) {
        ScriptEventRegistry.groupsFor(type).forEach((name, definitions) -> bindings.putMember(name, new ScriptEventGroupJS(name, definitions)));
    }

    @Override
    public ScriptEventRegistrar scriptEventRegistrar() {
        if (scriptEventRegistrar == null) {
            return ScriptEventBridge.super.scriptEventRegistrar();
        }
        return scriptEventRegistrar;
    }

    @Override
    public void clearListeners(ScriptType type) {
        for (var bus : lifecycleBuses(type)) {
            bus.clearTokens(type);
        }
        ScriptEventRegistry.clearListeners(type);
        if (type == ScriptType.STARTUP) {
            // Definitions are keyed by target type, not by the registering script's type.
            // A startup script can leave definitions under both SERVER and CLIENT.
            for (ScriptType target : ScriptType.all()) {
                ScriptEventRegistry.clearDefinitions(target);
            }
        }
    }

    @Override
    public ListenerBatch prepareCandidateListeners(ScriptType type,
            List<EventBusJS.PendingListener> pending) {
        return prepareListeners(type, pending, context -> true);
    }

    @Override
    public ListenerBatch preparePackListeners(ScriptType type,
            List<EventBusJS.PendingListener> pending,
            Set<Context> replaced) {
        return prepareListeners(type, pending, replaced::contains);
    }

    private ListenerBatch prepareListeners(ScriptType type,
            List<EventBusJS.PendingListener> pending,
            Predicate<Context> replaced) {
        List<EventBusJS.PendingCommit> commits =
                new ArrayList<>();
        try {
            for (var bus : lifecycleBuses(type)) {
                commits.add(bus.preparePendingListeners(type, pending, replaced));
            }
            commits.addAll(ScriptEventRegistry.preparePendingListeners(type, pending, replaced));
            return new ListenerBatch() {
                @Override
                public void finish() {
                    for (var commit : commits) commit.finish();
                }

                @Override
                public void rollback() {
                    for (int index = commits.size() - 1; index >= 0; index--) {
                        commits.get(index).rollback();
                    }
                }
            };
        } catch (Throwable failure) {
            for (int index = commits.size() - 1; index >= 0; index--) {
                try {
                    commits.get(index).rollback();
                } catch (Throwable cleanup) {
                    failure.addSuppressed(cleanup);
                }
            }
            if (failure instanceof RuntimeException runtimeFailure) throw runtimeFailure;
            if (failure instanceof Error errorFailure) throw errorFailure;
            throw new IllegalStateException("Failed to commit script listener batch", failure);
        }
    }

    @Override
    public void commitCandidateListeners(ScriptType type,
            List<EventBusJS.PendingListener> pending) {
        ListenerBatch batch = prepareCandidateListeners(type, pending);
        try {
            batch.finish();
        } catch (Throwable failure) {
            try {
                batch.rollback();
            } catch (Throwable cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    @Override
    public void clearListeners(ScriptType type, String scriptId) {
        for (var bus : lifecycleBuses(type)) {
            bus.clearTokens(type, scriptId);
        }
        ScriptEventRegistry.clearListeners(type, scriptId);
        if (type == ScriptType.STARTUP) {
            for (ScriptType target : ScriptType.all()) {
                ScriptEventRegistry.clearDefinitions(target, scriptId);
            }
        }
    }

    @Override
    public void clearListenersByPrefix(ScriptType type, String scriptIdPrefix) {
        for (var bus : lifecycleBuses(type)) {
            bus.clearTokensByPrefix(type, scriptIdPrefix);
        }
        ScriptEventRegistry.clearListenersByPrefix(type, scriptIdPrefix);
        for (ScriptType target : ScriptType.all()) {
            ScriptEventRegistry.clearDefinitionsByPrefix(target, scriptIdPrefix);
        }
    }
}
