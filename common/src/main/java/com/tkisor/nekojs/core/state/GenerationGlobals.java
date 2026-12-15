package com.tkisor.nekojs.core.state;

import com.tkisor.nekojs.api.ScriptType;

import java.util.ArrayList;
import java.util.List;
import com.tkisor.nekojs.NekoJS;

/// Provides one generation's type-private `global` and cross-type `shared` views.
/// Active generations write directly. A candidate reads its pending top-level changes
/// until commit or discard; mutations inside stored objects are not tracked.
///
/// Closing the generation evicts its guest values. Other values survive reloads
/// in the root-owned stores.
public final class GenerationGlobals implements AutoCloseable {

    private final GlobalStateStores stores;
    private final ScriptType scriptType;
    private final boolean transactional;
    private final GlobalStore privateStore;
    private final GlobalStore sharedStoreRef;
    private final GlobalStore.MapWriteSet privateWrites;
    private final GlobalStore.MapWriteSet sharedWrites;

    /// External plans registered by the candidate's owner thread.
    private final List<CandidateStatePlan> plans = new ArrayList<>();

    /**
     * UI roots bound to this generation. Only the owner thread reads and writes the list. Candidate
     * roots are registered while the candidate builds and become production roots when that
     * candidate commits; closing this generation releases all of them.
     */
    private final List<UiRoot> uiRoots = new ArrayList<>();

    private GlobalView globalView;
    private GlobalView sharedView;
    private volatile boolean closed;
    private volatile boolean published;

    GenerationGlobals(GlobalStateStores stores, ScriptType scriptType, boolean transactional) {
        this(stores, scriptType, transactional, stores.storeFor(scriptType));
    }

    GenerationGlobals(GlobalStateStores stores, ScriptType scriptType, boolean transactional, GlobalStore privateStore) {
        this.stores = stores;
        this.scriptType = scriptType;
        this.transactional = transactional;
        this.privateStore = privateStore;
        this.sharedStoreRef = stores.sharedStore();
        this.privateWrites = transactional ? new GlobalStore.MapWriteSet(privateStore) : null;
        this.sharedWrites = transactional ? new GlobalStore.MapWriteSet(sharedStoreRef) : null;
    }

    public ScriptType scriptType() {
        return scriptType;
    }

    public boolean isTransactional() {
        return transactional && !published;
    }

    /** The type-private {@code global} view of this generation, bound to its Context. */
    public GlobalView globalView() {
        if (globalView == null) {
            globalView = new GlobalView(this, privateStore, privateWrites);
        }
        return globalView;
    }

    /// Returns the view shared across script types in this root.
    public GlobalView sharedView() {
        if (sharedView == null) {
            sharedView = new GlobalView(this, sharedStoreRef, sharedWrites);
        }
        return sharedView;
    }

    // ---- Candidate external plans ----

    /// Adds a plan to an open, unpublished candidate. Other generations reject registration.
    public void addPlan(CandidateStatePlan plan) {
        if (plan == null) throw new NullPointerException("plan");
        synchronized (stores.lock) {
            if (!isTransactional()) {
                throw new IllegalStateException(
                        "generation of " + scriptType.name + " is not a candidate; plans join candidates only");
            }
            if (closed) {
                throw new IllegalStateException("generation already closed");
            }
            plans.add(plan);
        }
    }

    // ---- Joint preflight, joint publish and discard (transactional generations) ----

    /// Checks private and shared write versions under the root lock, then releases it
    /// before running external preflight callbacks. A [GlobalStateException] rejects the candidate.
    public void preflightJoint() {
        List<CandidateStatePlan> plansSnapshot;
        synchronized (stores.lock) {
            if (!isTransactional()) return;
            if (privateWrites != null) privateWrites.validate();
            if (sharedWrites != null) sharedWrites.validate();
            plansSnapshot = List.copyOf(plans);
        }
        for (CandidateStatePlan plan : plansSnapshot) {
            try {
                plan.preflight();
            } catch (GlobalStateException e) {
                throw e;
            } catch (Throwable t) {
                throw new GlobalStateException("state-plan-preflight:" + plan.domain(),
                        "candidate state plan '" + plan.domain() + "' failed joint preflight", t);
            }
        }
    }

    /// Under the root lock, rechecks both write sets for intervening commits, publishes
    /// external plans, then applies the private and shared writes together.
    ///
    /// Plans must not throw after preflight. A failing plan prevents both write sets from
    /// publishing but must handle its own partial effects.
    public void publishJoint() {
        synchronized (stores.lock) {
            if (!isTransactional()) return;
            stores.assertOpen();
            if (privateWrites != null) privateWrites.validate();
            if (sharedWrites != null) sharedWrites.validate();
            for (CandidateStatePlan plan : List.copyOf(plans)) {
                try {
                    plan.publish();
                } catch (Throwable t) {
                    throw new GlobalStateException("state-plan-publish:" + plan.domain(),
                            "candidate state plan '" + plan.domain() + "' violated its publish contract"
                                    + " (must not throw after preflight); global/shared write sets not published,"
                                    + " plan's own partial effects are its responsibility", t);
                }
            }
            if (privateWrites != null) privateWrites.apply(this);
            if (sharedWrites != null) sharedWrites.apply(this);
            published = true;
        }
    }

    /** Validate all participants before publishing any participant or external plan. */
    public static void preflightBatch(List<GenerationGlobals> participants) {
        if (participants.isEmpty()) return;
        var owner = participants.getFirst().stores;
        synchronized (owner.lock) {
            validateBatch(participants, owner);
        }
        participants.forEach(GenerationGlobals::preflightJoint);
    }

    /** One root lock protects joint publication, including conflicts between candidates. */
    public static void publishBatch(List<GenerationGlobals> participants) {
        if (participants.isEmpty()) return;
        var owner = participants.getFirst().stores;
        synchronized (owner.lock) {
            validateBatch(participants, owner);
            for (var participant : participants) {
                for (var plan : List.copyOf(participant.plans)) {
                    try {
                        plan.publish();
                    } catch (Throwable failure) {
                        throw new GlobalStateException("state-plan-publish:" + plan.domain(),
                                "Candidate plan violated its publish contract; state write sets were not published; "
                                        + "partial domain effects belong to the plan", failure);
                    }
                }
            }
            for (var participant : participants) {
                participant.privateWrites.apply(participant);
                participant.sharedWrites.apply(participant);
                participant.published = true;
            }
        }
    }

    public void finishPublishedPlans() {
        if (!published || closed) return;
        finishPlans(List.copyOf(plans));
    }

    public static void finishPlans(List<CandidateStatePlan> plans) {
        for (CandidateStatePlan plan : plans) {
            try {
                plan.afterCommit();
            } catch (Exception failure) {
                NekoJS.LOGGER.error("[NEKO-1022] Post-commit processing failed for {}", plan.domain(), failure);
            }
        }
    }

    private static void validateBatch(List<GenerationGlobals> participants, GlobalStateStores owner) {
        owner.assertOpen();
        List<GlobalStore.MapWriteSet> writes = new ArrayList<>();
        for (var participant : participants) {
            if (participant.stores != owner || !participant.isTransactional() || participant.closed) {
                throw new GlobalStateException("pack-batch-owner", "Candidate batch has an invalid state owner");
            }
            for (var write : List.of(participant.privateWrites, participant.sharedWrites)) {
                write.validate();
                if (writes.stream().anyMatch(write::overlaps)) {
                    throw new GlobalStateException("pack-batch-write-conflict",
                            "Candidate packages write the same shared state; no package was committed");
                }
                writes.add(write);
            }
        }
    }

    /** Fails or cancels a candidate: discards every write set and plan without touching the committed store. */
    public void discard() {
        List<CandidateStatePlan> toDiscard;
        synchronized (stores.lock) {
            if (privateWrites != null) privateWrites.discardOps();
            if (sharedWrites != null) sharedWrites.discardOps();
            toDiscard = List.copyOf(plans);
            plans.clear();
        }
        discardPlans(toDiscard);
    }

    /// Discards each plan independently so one cleanup failure cannot block the others.
    private void discardPlans(List<CandidateStatePlan> plansToDiscard) {
        for (CandidateStatePlan plan : plansToDiscard) {
            try {
                plan.discard();
            } catch (Throwable failure) {
                NekoJS.LOGGER.warn(
                        "[NEKO-1001] Candidate plan discard failed; candidate teardown continues; plan={}",
                        plan.domain(), failure);
            }
        }
    }

    // ---- Generation lifecycle ----

    /// Evicts this generation's guest values, closes its UI roots and discards remaining plans.
    /// Repeated calls have no effect.
    @Override
    public void close() {
        List<UiRoot> rootsToClose;
        List<CandidateStatePlan> plansToDiscard;
        synchronized (stores.lock) {
            if (closed) return;
            closed = true;
            rootsToClose = List.copyOf(uiRoots);
            uiRoots.clear();
            plansToDiscard = List.copyOf(plans);
            plans.clear();
        }
        privateStore.evictGuestOwned(this);
        sharedStoreRef.evictGuestOwned(this);
        closeUiRoots("generation-close", rootsToClose);
        discardPlans(plansToDiscard);
    }

    public boolean isClosed() {
        return closed;
    }

    // ---- UI root lifecycle ----

    /// A host UI root belongs to the generation that created it, including a candidate
    /// that never commits. Closing that generation releases its registered roots.
    public interface UiRoot {

        /**
         * Idempotent host-side release of the Screen, host nodes and input routing owned by
         * this root. Invoked on the generation owner thread; implementations must tolerate
         * repeated invocation and a partially failed earlier invocation.
         *
         * @param reason teardown path identifier used for diagnostics (e.g. {@code generation-close})
         */
        void closeForGeneration(String reason);
    }

    /// Registers a UI root on the owner thread. A closed generation cannot accept new roots.
    public void registerUiRoot(UiRoot root) {
        if (root == null) throw new NullPointerException("root");
        synchronized (stores.lock) {
            if (closed) {
                throw new IllegalStateException(
                        "[NEKO-7001] UI root registration rejected: the owning generation is already closed");
            }
            uiRoots.add(root);
        }
    }

    /** Removes a root that closed itself before its generation ended (owner thread only). */
    public void unregisterUiRoot(UiRoot root) {
        synchronized (stores.lock) {
            uiRoots.remove(root);
        }
    }

    /// Logs each release failure separately so cleanup continues with the remaining roots.
    private void closeUiRoots(String reason, List<UiRoot> rootsToClose) {
        if (rootsToClose.isEmpty()) return;
        for (UiRoot root : rootsToClose) {
            try {
                root.closeForGeneration(reason);
            } catch (Throwable failure) {
                NekoJS.LOGGER.warn(
                        "[NEKO-7005] UI root release failed during '{}'; generation teardown continues",
                        reason, failure);
            }
        }
    }
}
