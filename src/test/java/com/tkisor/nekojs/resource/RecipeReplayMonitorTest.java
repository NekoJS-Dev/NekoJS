package com.tkisor.nekojs.resource;

import com.tkisor.nekojs.api.recipe.IRecipeManagerExtension;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecipeReplayMonitorTest {
    @Test
    void aSuccessfulScriptPassDoesNotSatisfyTheResourcePassOnTheSameManager() {
        var manager = new Manager();
        var scriptReplay = RecipeReplayMonitor.observe(() -> manager);
        manager.complete(true);
        assertTrue(scriptReplay.succeeded());

        var resourceReplay = RecipeReplayMonitor.observe(() -> manager);
        assertFalse(resourceReplay.succeeded());
        manager.complete(false);
        manager.complete(true);
        assertFalse(resourceReplay.succeeded(), "A later success must not hide a failed replay in this pass.");

        var retry = RecipeReplayMonitor.observe(() -> manager);
        manager.complete(true);
        assertTrue(retry.succeeded(), "An earlier failed pass must not poison a clean retry.");
    }

    @Test
    void checksTheInstalledManagerEvenIfTheOldManagerReportsSuccess() {
        var previous = new Manager();
        var current = new AtomicReference<>(previous);
        var replay = RecipeReplayMonitor.observe(current::get);
        previous.complete(true);
        var installed = new Manager();
        current.set(installed);
        assertFalse(replay.succeeded(), "Restoring a table without completing a replay must fail the check.");
        installed.complete(false);
        assertFalse(replay.succeeded(), "A failing afterRecipes callback must fail the check.");
        installed.complete(true);
        assertFalse(replay.succeeded());
    }

    @Test
    void acceptsACleanReplacementAndRejectsAnUnsupportedHost() {
        var current = new AtomicReference<Object>(new Manager());
        var replay = RecipeReplayMonitor.observe(current::get);
        var replacement = new Manager();
        replacement.complete(true);
        current.set(replacement);
        assertTrue(replay.succeeded());
        var next = RecipeReplayMonitor.observe(current::get);
        current.set(new Object());
        assertFalse(next.succeeded());
        assertFalse(RecipeReplayMonitor.observe(current::get).succeeded());
    }

    private static final class Manager implements IRecipeManagerExtension {
        private int completed;
        private int failed;

        void complete(boolean success) {
            completed++;
            if (!success) failed++;
        }

        @Override
        public void nekojs$applyScripts() {
            throw new AssertionError("Observing a replay must not start another one.");
        }

        @Override
        public ReplayObservation nekojs$observeScriptReplays() {
            int before = completed;
            int failures = failed;
            return () -> completed > before && failed == failures;
        }

        @Override
        public boolean nekojs$scriptReplaysSucceededSinceCreation() {
            return completed > 0 && failed == 0;
        }
    }
}
