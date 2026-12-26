package com.tkisor.nekojs.resource;

import com.tkisor.nekojs.api.recipe.IRecipeManagerExtension;

import java.util.function.Supplier;

/// Tracks one replay across a reload that may replace the server's recipe manager.
public final class RecipeReplayMonitor {
    private RecipeReplayMonitor() {}

    /// Capture on the server thread immediately before the operation and check on the same thread
    /// after completion. A previous successful replay on a reused manager cannot satisfy this check.
    public static IRecipeManagerExtension.ReplayObservation observe(Supplier<?> currentManager) {
        Object previous = currentManager.get();
        IRecipeManagerExtension.ReplayObservation baseline = previous instanceof IRecipeManagerExtension extension
                ? extension.nekojs$observeScriptReplays() : () -> false;
        return () -> {
            Object current = currentManager.get();
            return current == previous ? baseline.succeeded()
                    : current instanceof IRecipeManagerExtension extension
                    && extension.nekojs$scriptReplaysSucceededSinceCreation();
        };
    }
}
