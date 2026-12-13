package com.tkisor.nekojs.client.posteffect;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.api.event.EventBusJS;
import com.tkisor.nekojs.core.lifecycle.CandidateDomainCollector;
import com.tkisor.nekojs.core.posteffect.PostEffectApplier;
import com.tkisor.nekojs.core.posteffect.PostEffectCandidatePlan;
import com.tkisor.nekojs.core.posteffect.PostEffectDeclaration;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import com.tkisor.nekojs.api.ScriptType;
import java.util.stream.Collectors;

/// The 26.x client {@link CandidateDomainCollector} for `ClientEvents.postEffects`.
/// During reload, {@link #collect} sends declarations from pending listeners to an inert
/// {@link PostEffectCandidatePlan}. {@link PostEffectCandidatePlan#publish()} invokes
/// {@link #apply} at commit. Runtime `PostEffects` controls remain separate.
///
/// Use {@link #activeGeneration()} and {@link #hasActiveDefinition} to check which definitions
/// belong to the installed generation.
public final class PostEffectDomainOwner implements CandidateDomainCollector, PostEffectApplier {

    /** Collector identity (enters the structured reload failure as {@code domain-collect:<id>}). */
    public static final String DOMAIN = PostEffectCandidatePlan.DOMAIN;

    private final EventBusJS<PostEffectEventJS, Void> postEffectsBus;
    private volatile long activeGeneration = -1L;
    private volatile Set<String> activeIds = Set.of();
    private volatile Diagnostics lastDiagnostics =
            new Diagnostics(Outcome.INITIAL, "none", -1L, 0, 0, List.of(), null);

    /// Creates a post-effect domain owner bound to the active loader's `ClientEvents.postEffects` bus.
    public PostEffectDomainOwner() {
        this(defaultPostEffectsBus());
    }

    /// Creates a post-effect domain owner bound to an explicit `postEffects` declaration bus.
    public PostEffectDomainOwner(EventBusJS<PostEffectEventJS, Void> postEffectsBus) {
        this.postEffectsBus = Objects.requireNonNull(postEffectsBus, "postEffectsBus");
    }

    private static EventBusJS<PostEffectEventJS, Void> defaultPostEffectsBus() {
//? if neoforge {
        return com.tkisor.nekojs.bindings.event.client.ClientEvents.POST_EFFECTS;
//?} else {
        /*return com.tkisor.nekojs.fabric.event.FabricClientEventBindings.POST_EFFECTS;
*///?}
    }

    // ---- CandidateDomainCollector (DOMAIN_PLAN phase) ----

    @Override
    public String domain() {
        return DOMAIN;
    }

    /** CLIENT-only domain: the collector never runs in SERVER/STARTUP/TEST candidates. */
    @Override
    public ScriptType scriptType() {
        return ScriptType.CLIENT;
    }

    @Override
    public void collect(CandidateDomainCollector.Handle handle) {
        // Initial loads and reloads share a domain generation counter independent of ScriptManager.
        PostEffectCandidatePlan plan = PostEffectCandidatePlan.beginBatch(
                this, activeGeneration + 1L, activeIds);
        try {
            handle.dispatch(postEffectsBus, new PostEffectEventJS(plan));
        } finally {
            // Seal the batch even if a listener throws.
            plan.finish();
        }
        handle.registerPlan(plan);
    }

    // ---- Initial generation (collection point after the first client script load) ----

    /// Initial load dispatches to active listeners and applies the plan immediately after
    /// preflight. Rejection ({@link Outcome#BLOCKED}) leaves the active generation unchanged.
    public void applyInitialPlan() {
        PostEffectCandidatePlan plan = PostEffectCandidatePlan.beginBatch(
                this, activeGeneration + 1L, activeIds);
        try {
            postEffectsBus.post(new PostEffectEventJS(plan));
        } catch (Throwable dispatchFailure) {
            plan.finish();
            lastDiagnostics = new Diagnostics(Outcome.RECOVERY_FAILED, "initial-dispatch",
                    activeGeneration, 0, 0, List.of(), String.valueOf(dispatchFailure));
            NekoJS.LOGGER.error("NekoJS post-effect initial dispatch failed; keeping the previous"
                    + " active generation", dispatchFailure);
            return;
        }
        plan.finish();
        try {
            plan.preflight();
        } catch (Throwable rejected) {
            lastDiagnostics = new Diagnostics(Outcome.BLOCKED, "initial", activeGeneration,
                    plan.installCount(), 0, List.of(), String.valueOf(rejected));
            NekoJS.LOGGER.error("NekoJS post-effect initial batch rejected (keeping the previous"
                    + " active generation): {}", rejected.toString());
            return;
        }
        apply(plan.declarations());
    }

    // ---- PostEffectApplier: preflight and commit-time application ----

    @Override
    public String adapterId() {
        return "26.x-client";
    }

    /// Validates each installation without publishing definitions or changing {@link #lastDiagnostics()}.
    /// Other domains may still reject the candidate. Only commit reports {@link Outcome#APPLIED}.
    @Override
    public void preflight(List<PostEffectDeclaration> declarations) {
        if (declarations == null || declarations.isEmpty()) return;
        for (PostEffectDeclaration declaration : declarations) {
            if (declaration.kind() != PostEffectDeclaration.Kind.INSTALL) continue;
            Identifier id = Identifier.tryParse(declaration.id());
            if (id == null) {
                throw new IllegalArgumentException("Invalid post-effect id: " + declaration.id());
            }
            PostEffectManager.Definition definition = PostEffectManager.parseDefinition(id,
                    declaration.chainJson(),
                    PostEffectManager.parseShaderMap(declaration.fragmentShaders()),
                    PostEffectManager.parseShaderMap(declaration.vertexShaders()));
            if (definition == null) {
                throw new IllegalArgumentException(
                        "Invalid post-effect chain JSON for " + declaration.id());
            }
        }
    }

    /// Installs the new generation on the owner thread. {@link #lastDiagnostics()} reports
    /// which definitions were retired.
    @Override
    public void apply(List<PostEffectDeclaration> declarations) {
        List<PostEffectDeclaration> batch = declarations == null ? List.of() : declarations;
        Map<Identifier, PostEffectManager.Definition> installed = new LinkedHashMap<>();
        Set<Identifier> retired = new LinkedHashSet<>();
        List<String> released = new ArrayList<>();
        long generation = activeGeneration + 1L;
        try {
            for (PostEffectDeclaration declaration : batch) {
                Identifier id = Identifier.tryParse(declaration.id());
                if (id == null) {
                    throw new IllegalArgumentException("Invalid post-effect id: " + declaration.id());
                }
                if (declaration.kind() == PostEffectDeclaration.Kind.RETIRE) {
                    retired.add(id);
                    released.add(declaration.id());
                    continue;
                }
                PostEffectManager.Definition definition = PostEffectManager.parseDefinition(id,
                        declaration.chainJson(),
                        PostEffectManager.parseShaderMap(declaration.fragmentShaders()),
                        PostEffectManager.parseShaderMap(declaration.vertexShaders()));
                if (definition == null) {
                    throw new IllegalArgumentException(
                            "Invalid post-effect chain JSON for " + declaration.id());
                }
                installed.put(id, definition);
            }
            // Omitting a previous definition retires it just like an explicit unregister.
            for (String previous : activeIds) {
                Identifier id = Identifier.tryParse(previous);
                if (id != null && !installed.containsKey(id)) {
                    retired.add(id);
                    released.add(previous);
                }
            }
            PostEffectManager.installGeneration(generation, installed, retired);
            activeGeneration = generation;
            activeIds = installed.keySet().stream().map(Identifier::toString)
                    .collect(Collectors.toUnmodifiableSet());
            lastDiagnostics = new Diagnostics(Outcome.APPLIED, "commit", generation,
                    installed.size(), retired.size(), List.copyOf(released), null);
        } catch (Throwable failure) {
            // A failure after successful preflight violates the commit contract.
            lastDiagnostics = new Diagnostics(Outcome.RECOVERY_FAILED, "commit", activeGeneration,
                    installed.size(), retired.size(), List.copyOf(released), String.valueOf(failure));
            throw failure;
        }
    }

    // Active generation and diagnostics

    /** Active declaration generation number ({@code -1} before the first commit). */
    public long activeGeneration() {
        return activeGeneration;
    }

    /** Whether the active declaration generation owns a definition for {@code id}. */
    public boolean hasActiveDefinition(Identifier id) {
        return id != null && activeIds.contains(id.toString());
    }

    /// Returns the most recent outcome recorded by this owner.
    public Diagnostics lastDiagnostics() {
        return lastDiagnostics;
    }

    /// Declaration outcomes. Passing {@link PostEffectDomainOwner#preflight} alone is not a commit.
    public enum Outcome {
        /** No declaration batch has been processed yet. */
        INITIAL,
        /** New generation installed at the commit point. */
        APPLIED,
        /// Initial preflight rejected the batch; the previous generation remains active.
        BLOCKED,
        /// Initial dispatch or commit failed.
        RECOVERY_FAILED
    }

    /** Diagnostics of the most recent declaration batch. */
    public record Diagnostics(Outcome outcome, String source, long generation, int installed,
                              int retired, List<String> releasedIds, String detail) {
    }
}
