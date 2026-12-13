package com.tkisor.nekojs.core.modification;

import java.util.List;

/// Platform adapter for {@link ModificationCandidatePlan}. Only NekoJS-managed fields with
/// restorable baselines participate in {@link #preflight(List)} and {@link #apply(List)}.
/// If commit throws, global and shared writes are withheld, but partial changes made by the
/// adapter are not rolled back.
public interface ModificationApplier {

    /** Adapter identifier used for diagnostics, such as {@code "26.x-shared"}. */
    String adapterId();

    /// Resolves targets and checks the entire batch against its baselines during `STATE_PLAN`,
    /// without visible side effects. Reject the batch if any field cannot be restored.
    void preflight(List<ModificationDeclaration> declarations);

    /// At commit, restores all managed baselines and applies the new plan in declaration order.
    /// Must not throw after preflight succeeds.
    void apply(List<ModificationDeclaration> declarations);
}
