package com.tkisor.nekojs.probe;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.api.surface.ApiTypeRef;
import com.tkisor.nekojs.probe.events.GlobalDecl;
import com.tkisor.nekojs.probe.events.ProbeAddGlobalEventJS;
import com.tkisor.nekojs.probe.events.ProbeAssignTypeEventJS;
import com.tkisor.nekojs.probe.events.ProbeEvents;
import com.tkisor.nekojs.probe.events.ProbeModifyTypeEventJS;
import com.tkisor.nekojs.probe.events.ProbeOverrides;
import com.tkisor.nekojs.probe.events.ProbeSnippetEventJS;
import com.tkisor.nekojs.probe.events.Snippet;
import com.tkisor.nekojs.probe.ir.TypeDecl;
import com.tkisor.nekojs.probe.ir.TypeReflector;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import com.tkisor.nekojs.core.error.Diagnostics;

/// Builds the shared IR for {@link ProbeCoordinator}. Global `probe.assign_type` mappings
/// run before `probe.modify_type`, so explicit parameter edits take precedence.
final class ProbeIrBuilder {

    private ProbeIrBuilder() {
    }

    /// Reflects classes in parallel, then applies overrides serially in collection order.
    /// Ordinary reflection failures omit the class; listener failures can leave partial edits.
    /// Both produce warnings. Returns an unmodifiable list.
    static List<TypeDecl> buildAndMutateIr(Collection<Class<?>> collected, Map<String, ApiTypeRef> assignMap,
                                            ExecutorService pool, List<String> warnings) {
        List<Class<?>> ordered = new ArrayList<>(collected);
        if (ordered.isEmpty()) return List.of();

        Map<String, TypeDecl> ir = new LinkedHashMap<>();
        {
            List<Future<TypeDecl>> futures = new ArrayList<>(ordered.size());
            for (Class<?> c : ordered) {
                futures.add(pool.submit(() -> new TypeReflector().reflect(c)));
            }
            for (int i = 0; i < futures.size(); i++) {
                String fqn = ordered.get(i).getName();
                try {
                    ir.put(fqn, futures.get(i).get());
                } catch (InterruptedException e) {
                    // Abort on interruption rather than publishing an incomplete IR.
                    Thread.currentThread().interrupt();
                    futures.forEach(pending -> pending.cancel(true));
                    throw new IllegalStateException("Interrupted while building shared probe IR", e);
                } catch (ExecutionException failure) {
                    Throwable cause = failure.getCause() == null ? failure : failure.getCause();
                    if (cause instanceof VirtualMachineError || cause instanceof ThreadDeath) {
                        futures.forEach(pending -> pending.cancel(true));
                        throw (Error) cause;
                    }
                    String warning = "[NEKO-4029] Probe type reflection failed for " + fqn
                            + "; its shared declaration was omitted (" + cause + ")";
                    warnings.add(warning);
                    Diagnostics.report("probe-ir", Diagnostics.Severity.WARN,
                            warning, cause);
                }
            }
        }
        // Global redirections mark affected types for rendering.
        if (assignMap != null && !assignMap.isEmpty()) {
            for (TypeDecl d : ir.values()) ProbeAssignTypeEventJS.applyTo(d, assignMap);
        }
        if (!ir.isEmpty() && ProbeEvents.MODIFY_TYPE.hasListeners()) {
            try {
                ProbeEvents.MODIFY_TYPE.post(new ProbeModifyTypeEventJS(ir));
            } catch (Exception t) {
                NekoJS.LOGGER.error("probe.modify_type event threw; edits may be incomplete", t);
                warnings.add("probe.modify_type event threw; edits may be incomplete (" + t + ")");
            }
        }
        return List.copyOf(ir.values());
    }

    /**
     * Fires {@code probe.assign_type} once and returns the collected mapping from Java FQN to
     * custom type.
     */
    static Map<String, ApiTypeRef> fireAssignType(List<String> warnings) {
        ProbeAssignTypeEventJS ev = new ProbeAssignTypeEventJS();
        try {
            ProbeEvents.ASSIGN_TYPE.post(ev);
        } catch (Exception t) {
            NekoJS.LOGGER.error("probe.assign_type event threw; assignments may be incomplete", t);
            warnings.add("probe.assign_type event threw; assignments may be incomplete (" + t + ")");
        }
        return ev.assignments();
    }

    /**
     * Fires {@code probe.add_global} and {@code probe.snippets}, each only when it has listeners,
     * and returns the combined result.
     */
    static ProbeOverrides fireOverrides(List<String> warnings) {
        List<GlobalDecl> globals = List.of();
        List<Snippet> snippets = List.of();
        if (ProbeEvents.ADD_GLOBAL.hasListeners()) {
            ProbeAddGlobalEventJS ev = new ProbeAddGlobalEventJS();
            try {
                ProbeEvents.ADD_GLOBAL.post(ev);
            } catch (Exception t) {
                NekoJS.LOGGER.error("probe.add_global event threw", t);
                warnings.add("probe.add_global event threw (" + t + ")");
            }
            globals = ev.globals();
        }
        if (ProbeEvents.SNIPPETS.hasListeners()) {
            ProbeSnippetEventJS ev = new ProbeSnippetEventJS();
            try {
                ProbeEvents.SNIPPETS.post(ev);
            } catch (Exception t) {
                NekoJS.LOGGER.error("probe.snippets event threw", t);
                warnings.add("probe.snippets event threw (" + t + ")");
            }
            snippets = ev.snippets();
        }
        return new ProbeOverrides(globals, snippets);
    }
}
